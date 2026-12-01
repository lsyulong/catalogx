package io.catalogx.plugins.gravitino;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.spi.MetadataProvider;
import io.catalogx.spi.ProviderCallException;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;

final class MetadataClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper RESPONSE_JSON =
            new ObjectMapper()
                    .enable(
                            com.fasterxml.jackson.databind.DeserializationFeature
                                    .USE_BIG_INTEGER_FOR_INTS)
                    .enable(
                            com.fasterxml.jackson.databind.DeserializationFeature
                                    .USE_BIG_DECIMAL_FOR_FLOATS);
    private static final MetadataProvider.Manifest MANIFEST = load();
    private final HttpClient client;
    private final URI base;
    private final String authorization;

    MetadataClient(HttpClient client, String endpoint, String authorization) {
        this.client = client;
        this.base =
                endpoint == null || endpoint.isBlank()
                        ? null
                        : URI.create(endpoint.endsWith("/") ? endpoint : endpoint + "/");
        this.authorization = authorization == null ? "" : authorization;
        if (base != null
                && (!Set.of("http", "https").contains(base.getScheme())
                        || base.getHost() == null
                        || base.getUserInfo() != null
                        || base.getRawQuery() != null
                        || base.getRawFragment() != null))
            throw new IllegalArgumentException("Invalid Gravitino endpoint");
    }

    MetadataProvider.Manifest manifest() {
        return MANIFEST;
    }

    private static MetadataProvider.Manifest load() {
        try (var stream = MetadataClient.class.getResourceAsStream("/gravitino-operations.json")) {
            if (stream == null) throw new IllegalStateException("Missing Gravitino contract");
            return JSON.readValue(stream, MetadataProvider.Manifest.class);
        } catch (java.io.IOException error) {
            throw new IllegalStateException("Invalid Gravitino contract", error);
        }
    }

    MetadataProvider.Reply invoke(MetadataProvider.Request input) {
        var operation =
                MANIFEST.operations().stream()
                        .filter(o -> o.id().equals(input.operationId()))
                        .findFirst()
                        .orElseThrow(() -> failure(400, false, "未定义的目录管理操作"));
        if (!operation.available()) throw failure(403, false, "原始凭据只允许服务端委派，不向控制台提供");
        var target = bindTarget(operation, input);
        Object body = validateBody(operation, input.body());
        if (base == null) throw failure(503, false, "尚未配置 Gravitino 服务地址");
        return exchange(operation, request(operation, target, encodeBody(body)));
    }

    private static String bindTarget(
            MetadataProvider.Operation operation, MetadataProvider.Request input) {
        String path = operation.path();
        Set<String> pathKeys = new HashSet<>();
        Set<String> queryKeys = new HashSet<>();
        List<String> query = new ArrayList<>();
        for (var parameter : operation.parameters()) {
            String name = parameter.name();
            switch (parameter.location()) {
                case "path" -> {
                    pathKeys.add(name);
                    path =
                            path.replace(
                                    "{" + name + "}", pathSegment(name, input.path().get(name)));
                }
                case "query" -> {
                    queryKeys.add(name);
                    addQueryOption(query, parameter, input.query().get(name));
                }
                default -> {}
            }
        }
        if (!pathKeys.containsAll(input.path().keySet())
                || !queryKeys.containsAll(input.query().keySet()))
            throw failure(400, false, "请求包含未定义的目录参数");
        if (path.contains("{")) throw failure(400, false, "目录对象标识不完整");
        return query.isEmpty() ? path : path + "?" + String.join("&", query);
    }

    private static String pathSegment(String name, String value) {
        if (value == null
                || value.isBlank()
                || value.length() > 512
                || value.chars()
                        .anyMatch(
                                c -> c == '/' || c == '%' || c == '\\' || Character.isISOControl(c))
                || value.equals(".")
                || value.equals("..")) throw failure(400, false, "目录对象标识无效：" + name);
        return encode(value);
    }

    private static void addQueryOption(
            List<String> query, MetadataProvider.Parameter parameter, Object value) {
        if (value == null) {
            if (parameter.required()) throw failure(400, false, "缺少必填选项：" + parameter.name());
            return;
        }
        value = ContractValidator.normalize(parameter.schema(), value);
        ContractValidator.validate(parameter.schema(), value);
        String key = encode(parameter.name()) + "=";
        if (!(value instanceof List<?> values)) {
            query.add(key + encode(scalar(value)));
            return;
        }
        List<String> parts = values.stream().map(MetadataClient::scalar).toList();
        if (parameter.explode()) parts.forEach(part -> query.add(key + encode(part)));
        else query.add(key + encode(String.join(",", parts)));
    }

    private static Object validateBody(MetadataProvider.Operation operation, Object body) {
        if (operation.bodyRequired() && body == null) throw failure(400, false, "操作内容不能为空");
        Object normalizedBody = ContractValidator.normalize(operation.bodySchema(), body);
        if (normalizedBody != null)
            ContractValidator.validate(operation.bodySchema(), normalizedBody);
        if (operation.readOnly() && body != null) throw failure(400, false, "读取操作不能包含变更内容");
        return normalizedBody;
    }

    private static byte[] encodeBody(Object body) {
        byte[] payload;
        try {
            payload = body == null ? new byte[0] : JSON.writeValueAsBytes(body);
        } catch (java.io.IOException error) {
            throw failure(400, false, "无法编码目录变更内容");
        }
        if (payload.length > 32768) throw failure(400, false, "目录变更内容超过 32 KiB 上限");
        return payload;
    }

    private HttpRequest request(
            MetadataProvider.Operation operation, String target, byte[] payload) {
        var builder =
                HttpRequest.newBuilder(base.resolve("api" + target))
                        .timeout(Duration.ofSeconds(8))
                        .header("Accept", "application/vnd.gravitino.v1+json, application/json")
                        .header("Content-Type", "application/json");
        if (!authorization.isBlank()) builder.header("Authorization", authorization);
        return builder.method(
                        operation.method(),
                        payload.length == 0
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofByteArray(payload))
                .build();
    }

    private MetadataProvider.Reply exchange(
            MetadataProvider.Operation operation, HttpRequest request) {
        var buffer = new ByteArrayOutputStream();
        var pending =
                client.sendAsync(
                        request,
                        HttpResponse.BodyHandlers.ofByteArrayConsumer(
                                part ->
                                        part.ifPresent(
                                                bytes -> {
                                                    if (buffer.size() + bytes.length
                                                            > 2 * 1024 * 1024)
                                                        throw new IllegalStateException(
                                                                "Response limit exceeded");
                                                    buffer.writeBytes(bytes);
                                                })));
        try {
            return decode(operation, pending.get(8, TimeUnit.SECONDS).statusCode(), buffer);

        } catch (InterruptedException error) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw failure(503, !operation.readOnly(), "目录请求已中断，变更结果需核对");
        } catch (TimeoutException | ExecutionException | java.io.IOException error) {
            pending.cancel(true);
            throw failure(503, !operation.readOnly(), "目录请求未完成，变更结果需核对后再重试");
        }
    }

    private static MetadataProvider.Reply decode(
            MetadataProvider.Operation operation, int status, ByteArrayOutputStream buffer)
            throws java.io.IOException {
        if (status < 200 || status >= 300) throw rejected(operation, status);
        Map<String, Object> document =
                buffer.size() == 0
                        ? Map.of()
                        : RESPONSE_JSON.readValue(
                                buffer.toByteArray(), new TypeReference<Map<String, Object>>() {});
        if (document.get("code") instanceof Number code && code.intValue() != 0)
            throw failure(502, !operation.readOnly(), "Gravitino 返回了失败结果");
        return new MetadataProvider.Reply(status, redact(document));
    }

    private static ProviderCallException rejected(
            MetadataProvider.Operation operation, int status) {
        boolean uncertain = status >= 500 || status < 400;
        int mapped =
                switch (status) {
                    case 404, 409 -> status;
                    default -> uncertain ? 502 : 400;
                };
        return failure(
                mapped, !operation.readOnly() && uncertain, "Gravitino 拒绝或未完成此操作，请检查对象、能力及服务身份权限");
    }

    private static String scalar(Object value) {
        if (!(value instanceof String || value instanceof Number || value instanceof Boolean))
            throw failure(400, false, "目录选项必须为简单值");
        String text = value.toString();
        if (text.length() > 2048 || text.indexOf('\0') >= 0) throw failure(400, false, "目录选项过长或无效");
        return text;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static ProviderCallException failure(int status, boolean uncertain, String message) {
        return new ProviderCallException(status, uncertain, message);
    }

    private static Map<String, Object> redact(Map<String, Object> source) {
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach(
                (key, value) ->
                        result.put(
                                key,
                                key.toLowerCase(Locale.ROOT)
                                                .matches(
                                                        ".*(password|secret|token|credential|authorization|private.?key|access.?key).*")
                                        ? "[REDACTED]"
                                        : safe(value)));
        return result;
    }

    private static Object safe(Object value) {
        if (value instanceof java.math.BigDecimal decimal) return decimal.toString();
        if (value instanceof java.math.BigInteger integer
                && integer.abs().compareTo(java.math.BigInteger.valueOf(9007199254740991L)) > 0)
            return integer.toString();
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> typed = new LinkedHashMap<>();
            map.forEach((key, child) -> typed.put(key.toString(), child));
            return redact(typed);
        }
        if (value instanceof List<?> list) return list.stream().map(MetadataClient::safe).toList();
        if (value instanceof String text)
            return text.replaceAll("(?i)(://)[^/@\\s]+:[^/@\\s]+@", "$1[REDACTED]@")
                    .replaceAll(
                            "(?i)((?:password|token|secret|access_key|secret_key)=)[^&;\\s]+",
                            "$1[REDACTED]");
        return value;
    }
}

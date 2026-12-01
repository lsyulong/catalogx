package io.catalogx.plugins.gravitino;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.spi.MetadataProvider;
import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderException;
import io.catalogx.spi.ProviderHealth;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Versioned Gravitino discovery and management adapter. Query routing is configured separately. */
public final class GravitinoProvider
        implements MetadataProvider, io.catalogx.spi.InventoryProvider {
    private final MetadataClient management;
    private final URI endpoint;
    private final String authorization;
    private final HttpClient client =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json = new ObjectMapper();

    public GravitinoProvider(String endpoint, String authorization) {
        this.endpoint = endpoint == null || endpoint.isBlank() ? null : URI.create(endpoint);
        this.authorization = authorization == null ? "" : authorization;
        management = new MetadataClient(client, endpoint, authorization);
        if (this.endpoint != null
                && (!Set.of("http", "https").contains(this.endpoint.getScheme())
                        || this.endpoint.getHost() == null
                        || this.endpoint.getUserInfo() != null)) {
            throw new IllegalArgumentException(
                    "Gravitino endpoint must be an HTTP(S) origin without credentials");
        }
    }

    @Override
    public long identifiers(
            String metalake,
            String catalog,
            String schema,
            String kind,
            long maxEntries,
            Duration timeout,
            java.util.function.Consumer<String> consumer) {
        if (endpoint == null
                || maxEntries < 1
                || maxEntries > 100000
                || timeout.isNegative()
                || timeout.isZero()
                || timeout.compareTo(Duration.ofHours(1)) > 0)
            throw new ProviderException("无效目录扫描配置");
        String type =
                switch (kind) {
                    case "TABLE" -> "tables";
                    case "FILESET" -> "filesets";
                    case "TOPIC" -> "topics";
                    case "MODEL" -> "models";
                    case "FUNCTION" -> "functions";
                    default -> throw new ProviderException("不支持此清单类型");
                };
        var builder =
                HttpRequest.newBuilder(
                                endpoint.resolve(
                                        base(metalake, catalog)
                                                + "/schemas/"
                                                + segment(schema)
                                                + "/"
                                                + type))
                        .timeout(timeout)
                        .header("Accept", "application/vnd.gravitino.v1+json")
                        .GET();
        if (!authorization.isEmpty()) builder.header("Authorization", authorization);
        var timer =
                java.util.concurrent.Executors.newSingleThreadScheduledExecutor(
                        r -> {
                            var t = new Thread(r, "catalogx-inventory-deadline");
                            t.setDaemon(true);
                            return t;
                        });
        try {
            var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var input = response.body()) {
                if (response.statusCode() != 200) throw new ProviderException("目录清单读取失败");
                var deadline =
                        timer.schedule(
                                () -> {
                                    try {
                                        input.close();
                                    } catch (IOException ignored) {
                                    }
                                },
                                timeout.toMillis(),
                                java.util.concurrent.TimeUnit.MILLISECONDS);
                try {
                    var bounded =
                            new java.io.FilterInputStream(input) {
                                long bytes;

                                private void check(int n) throws IOException {
                                    if (n > 0 && (bytes += n) > 64L * 1024 * 1024)
                                        throw new IOException("Inventory byte budget");
                                }

                                public int read() throws IOException {
                                    int n = in.read();
                                    check(n < 0 ? 0 : 1);
                                    return n;
                                }

                                public int read(byte[] b, int off, int len) throws IOException {
                                    int n = in.read(b, off, len);
                                    check(n);
                                    return n;
                                }
                            };
                    var factory = new com.fasterxml.jackson.core.JsonFactory();
                    factory.enable(
                            com.fasterxml.jackson.core.JsonParser.Feature
                                    .STRICT_DUPLICATE_DETECTION);
                    factory.setStreamReadConstraints(
                            com.fasterxml.jackson.core.StreamReadConstraints.builder()
                                    .maxNestingDepth(16)
                                    .maxStringLength(2000)
                                    .maxNumberLength(20)
                                    .build());
                    try (var parser = factory.createParser(bounded)) {
                        if (parser.nextToken() != com.fasterxml.jackson.core.JsonToken.START_OBJECT)
                            throw new ProviderException("清单响应不是对象");
                        int code = -1;
                        boolean found = false;
                        long count = 0;
                        while (parser.nextToken()
                                != com.fasterxml.jackson.core.JsonToken.END_OBJECT) {
                            if (parser.currentToken()
                                    != com.fasterxml.jackson.core.JsonToken.FIELD_NAME)
                                throw new ProviderException("清单响应未完整结束");
                            String field = parser.currentName();
                            parser.nextToken();
                            if (field.equals("code")) {
                                code = parser.getIntValue();
                            } else if (field.equals("identifiers")) {
                                if (found
                                        || parser.currentToken()
                                                != com.fasterxml.jackson.core.JsonToken.START_ARRAY)
                                    throw new ProviderException("清单数组无效");
                                found = true;
                                while (parser.nextToken()
                                        != com.fasterxml.jackson.core.JsonToken.END_ARRAY) {
                                    if (parser.currentToken()
                                            != com.fasterxml.jackson.core.JsonToken.START_OBJECT)
                                        throw new ProviderException("清单对象格式无效");
                                    String name = null;
                                    while (parser.nextToken()
                                            != com.fasterxml.jackson.core.JsonToken.END_OBJECT) {
                                        if (parser.currentToken()
                                                != com.fasterxml.jackson.core.JsonToken.FIELD_NAME)
                                            throw new ProviderException("清单标识不完整");
                                        String key = parser.currentName();
                                        parser.nextToken();
                                        if (key.equals("name")) {
                                            if (name != null
                                                    || !parser.currentToken().isScalarValue()
                                                    || parser.currentToken()
                                                            != com.fasterxml.jackson.core.JsonToken
                                                                    .VALUE_STRING)
                                                throw new ProviderException("清单名称无效");
                                            name = parser.getText();
                                        } else parser.skipChildren();
                                    }
                                    if (name == null
                                            || name.isBlank()
                                            || name.length() > 120
                                            || ++count > maxEntries)
                                        throw new ProviderException("清单超过条目预算或名称无效");
                                    consumer.accept(name);
                                }
                            } else parser.skipChildren();
                        }
                        if (code != 0 || !found || parser.nextToken() != null)
                            throw new ProviderException("清单协议未完整确认");
                        return count;
                    }
                } finally {
                    deadline.cancel(false);
                }
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new ProviderException("目录清单请求已中断");
        } catch (IOException error) {
            throw new ProviderException("目录清单未完整读取，不能推断来源缺失");
        } finally {
            timer.shutdownNow();
        }
    }

    @Override
    public ProviderDescriptor descriptor() {
        return new ProviderDescriptor(
                "gravitino",
                "Gravitino",
                ProviderDescriptor.Kind.CATALOG,
                Set.of(
                        ProviderDescriptor.Capability.SERVICE_HEALTH,
                        ProviderDescriptor.Capability.CATALOG_DISCOVERY,
                        ProviderDescriptor.Capability.CATALOG_INVENTORY,
                        ProviderDescriptor.Capability.METADATA_ADMIN),
                endpoint != null);
    }

    @Override
    public ProviderHealth probe() {
        if (endpoint == null)
            return new ProviderHealth(ProviderHealth.State.DISABLED, "尚未配置目录服务连接", Instant.now());
        try {
            boolean healthy = get("/api/health/ready").statusCode() == 200;
            return new ProviderHealth(
                    healthy ? ProviderHealth.State.AVAILABLE : ProviderHealth.State.UNREACHABLE,
                    healthy ? "目录服务可访问" : "目录服务尚未就绪",
                    Instant.now());
        } catch (ProviderException error) {
            return new ProviderHealth(
                    ProviderHealth.State.UNREACHABLE, error.getMessage(), Instant.now());
        }
    }

    @Override
    public List<CatalogReference> listCatalogs(String metalake) {
        if (endpoint == null) throw new ProviderException("尚未配置目录服务连接");
        var response = get("/api/metalakes/" + segment(metalake) + "/catalogs?details=true");
        if (response.statusCode() != 200 || response.body().length() > 1048576)
            throw new ProviderException("目录服务未返回有效结果");
        try {
            var payload = json.readTree(response.body());
            if (payload.path("code").asInt(-1) != 0 || !payload.path("catalogs").isArray())
                throw new ProviderException("目录服务响应格式不兼容");
            if (payload.path("catalogs").size() > 1000) throw new ProviderException("目录数量超过当前预览上限");
            List<CatalogReference> results = new ArrayList<>();
            for (var item : payload.path("catalogs")) {
                if (!item.path("name").isTextual() || item.path("name").asText().isBlank())
                    throw new ProviderException("目录服务响应缺少名称");
                results.add(new CatalogReference(item.path("name").asText(), metalake));
            }
            return List.copyOf(results);
        } catch (IOException error) {
            throw new ProviderException("目录服务响应无法解析");
        }
    }

    @Override
    public List<String> listSchemas(String metalake, String catalog) {
        return identifiers(base(metalake, catalog) + "/schemas");
    }

    @Override
    public List<String> listTables(String metalake, String catalog, String schema) {
        return identifiers(base(metalake, catalog) + "/schemas/" + segment(schema) + "/tables");
    }

    @Override
    public TableReference loadTable(String metalake, String catalog, String schema, String table) {
        var data =
                payload(
                                base(metalake, catalog)
                                        + "/schemas/"
                                        + segment(schema)
                                        + "/tables/"
                                        + segment(table))
                        .path("table");
        if (!data.path("name").isTextual() || !table.equals(data.path("name").asText()))
            throw new ProviderException("目录服务返回了不匹配的表标识");
        return new TableReference(table, data.path("comment").asText(""));
    }

    private List<String> identifiers(String path) {
        var values = payload(path).path("identifiers");
        if (!values.isArray() || values.size() > 1000)
            throw new ProviderException("目录响应无效或超过 1000 项预览上限");
        List<String> names = new ArrayList<>();
        for (var value : values) {
            if (!value.path("name").isTextual()) throw new ProviderException("目录响应缺少名称");
            names.add(value.path("name").asText());
        }
        return List.copyOf(names);
    }

    private com.fasterxml.jackson.databind.JsonNode payload(String path) {
        if (endpoint == null) throw new ProviderException("尚未配置目录服务连接");
        var response = get(path);
        if (response.statusCode() != 200) throw new ProviderException("目录服务未返回有效结果");
        try {
            var value = json.readTree(response.body());
            if (value.path("code").asInt(-1) != 0) throw new ProviderException("目录响应格式不兼容");
            return value;
        } catch (IOException error) {
            throw new ProviderException("目录响应无法解析");
        }
    }

    private static String base(String metalake, String catalog) {
        return "/api/metalakes/" + segment(metalake) + "/catalogs/" + segment(catalog);
    }

    private static String segment(String value) {
        if (value == null
                || value.isBlank()
                || value.length() > 128
                || value.equals(".")
                || value.equals("..")
                || value.chars()
                        .anyMatch(
                                c ->
                                        c == '/'
                                                || c == '\\'
                                                || c == '%'
                                                || Character.isISOControl(c)))
            throw new ProviderException("目录对象标识无效");
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private record Response(int statusCode, String body) {}

    private Response get(String path) {
        var request =
                HttpRequest.newBuilder(
                                URI.create(
                                                endpoint.toString().endsWith("/")
                                                        ? endpoint.toString()
                                                        : endpoint + "/")
                                        .resolve(path.startsWith("/") ? path.substring(1) : path))
                        .timeout(Duration.ofSeconds(3))
                        .header("Accept", "application/vnd.gravitino.v1+json");
        if (!authorization.isBlank()) request.header("Authorization", authorization);
        var body = new java.io.ByteArrayOutputStream();
        var pending =
                client.sendAsync(
                        request.GET().build(),
                        HttpResponse.BodyHandlers.ofByteArrayConsumer(
                                chunk ->
                                        chunk.ifPresent(
                                                bytes -> {
                                                    if (body.size() + bytes.length > 1048576)
                                                        throw new ProviderException(
                                                                "目录响应超过 1 MiB 上限");
                                                    body.writeBytes(bytes);
                                                })));
        try {
            var response = pending.get(3, java.util.concurrent.TimeUnit.SECONDS);
            return new Response(response.statusCode(), body.toString(StandardCharsets.UTF_8));
        } catch (InterruptedException error) {
            pending.cancel(true);
            Thread.currentThread().interrupt();
            throw new ProviderException("目录服务请求已中断");
        } catch (java.util.concurrent.TimeoutException error) {
            pending.cancel(true);
            throw new ProviderException("目录服务请求超时");
        } catch (java.util.concurrent.ExecutionException error) {
            throw new ProviderException("目录服务连接失败");
        }
    }

    @Override
    public void close() {
        client.close();
    }

    @Override
    public Manifest manifest() {
        return management.manifest();
    }

    @Override
    public Reply invoke(Request request) {
        return management.invoke(request);
    }
}

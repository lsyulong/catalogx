package io.catalogx.server.runtime;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.connections.ConnectionService;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.LanceSearch;
import io.catalogx.spi.MetadataProvider;
import io.catalogx.spi.ProviderException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class LanceSearchService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final LanceSearch.Describe UNSUPPORTED =
            new LanceSearch.Describe(List.of(), List.of());
    private final CatalogRepository catalog;
    private final AccessService access;
    private final ConnectionService connections;
    private final ConnectionRuntime runtime;
    private final String workspace;
    private final String connection;
    private final String token;
    private final URI worker;
    private final HttpClient http =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public LanceSearchService(
            CatalogRepository catalog,
            AccessService access,
            ConnectionService connections,
            ConnectionRuntime runtime,
            String endpoint,
            String workspace,
            String connection,
            String token,
            boolean production) {
        this.catalog = catalog;
        this.access = access;
        this.connections = connections;
        this.runtime = runtime;
        this.workspace = workspace;
        this.connection = connection;
        this.token = token;
        if (endpoint.isBlank() && workspace.isBlank() && connection.isBlank() && token.isBlank()) {
            worker = null;
            return;
        }
        Checks.id(workspace);
        Checks.id(connection);
        var uri = URI.create(endpoint);
        if (uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || (!uri.getPath().isEmpty() && !uri.getPath().equals("/"))
                || !("https".equals(uri.getScheme())
                        || !production && "http".equals(uri.getScheme()))
                || !token.matches("[a-zA-Z0-9_-]{32,128}"))
            throw new IllegalArgumentException("Invalid Lance worker configuration");
        worker = uri.resolve("/search");
    }

    public LanceSearch.Describe describe(Actor actor, String space, String id) {
        if (worker == null || !workspace.equals(space) || !actor.administrator())
            return UNSUPPORTED;
        if (access.requireMember(actor, space) != io.catalogx.core.workspace.Workspace.Role.OWNER)
            return UNSUPPORTED;
        var target = target(actor, space, id);
        return target == null
                ? UNSUPPORTED
                : send(target.location(), null, LanceSearch.Describe.class);
    }

    public LanceSearch.Result search(
            Actor actor, String space, String id, LanceSearch.Input input) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, space);
        if (worker == null || !workspace.equals(space)) throw DomainException.missing();
        var target = target(actor, space, id);
        if (target == null) throw DomainException.missing();
        var result = send(target.location(), input, LanceSearch.Result.class);
        access.requireOwner(actor, space);
        catalog.userById(actor.id())
                .filter(
                        user ->
                                user.enabled()
                                        && user.administrator()
                                        && !user.mustChangePassword())
                .orElseThrow(DomainException::denied);
        if (catalog.asset(space, id)
                        .filter(asset -> asset.version() == target.assetVersion())
                        .isEmpty()
                || connections.stored(actor, space, connection).connection().version()
                        != target.connectionVersion()) throw DomainException.conflict();
        catalog.recordEvent(space, actor, "LANCE_VECTOR_SEARCHED", id, "执行 Lance 向量检索");
        return result;
    }

    private record Target(String location, long assetVersion, long connectionVersion) {}

    private Target target(Actor actor, String space, String id) {
        var asset = catalog.asset(space, Checks.id(id)).orElseThrow(DomainException::missing);
        String prefix = "gravitino+instance://" + connection + "/";
        if (!"TABLE".equals(asset.kind())
                || asset.source() == null
                || !asset.source().startsWith(prefix)) return null;
        String[] parts = asset.source().substring(prefix.length()).split("/", -1);
        if (parts.length != 5 || !parts[3].equals("table")) return null;
        var stored = connections.stored(actor, space, connection).connection();
        if (!stored.enabled()
                || !stored.provider().equals("gravitino")
                || stored.scopeMetalake().isBlank()
                || stored.scopeMetalake().equals("*")
                || stored.scopeCatalog().isBlank()
                || stored.scopeCatalog().equals("*")
                || !stored.scopeMetalake().equals(decode(parts[0]))
                || !stored.scopeCatalog().equals(decode(parts[1]))) return null;
        String tableName = decode(parts[4]);
        try (var lease = runtime.acquire(actor, space, connection)) {
            if (!(lease.provider() instanceof MetadataProvider metadata)) return null;
            var document =
                    metadata.invoke(
                                    new MetadataProvider.Request(
                                            "loadTable",
                                            Map.of(
                                                    "metalake",
                                                    stored.scopeMetalake(),
                                                    "catalog",
                                                    stored.scopeCatalog(),
                                                    "schema",
                                                    decode(parts[2]),
                                                    "table",
                                                    tableName),
                                            Map.of(),
                                            null))
                            .document();
            if (!(document.get("table") instanceof Map<?, ?> table)
                    || !tableName.equals(table.get("name"))
                    || !(table.get("properties") instanceof Map<?, ?> properties)
                    || !"lance".equals(properties.get("format"))
                    || !(properties.get("location") instanceof String location)
                    || location.isBlank()) return null;
            return new Target(location, asset.version(), stored.version());
        } catch (ProviderException error) {
            throw new DomainException(503, "LANCE_METADATA_UNAVAILABLE", "暂时无法读取 Lance 资产元数据");
        }
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private <T> T send(String location, LanceSearch.Input input, Class<T> type) {
        var bytes = new ByteArrayOutputStream();
        java.util.concurrent.CompletableFuture<HttpResponse<Void>> response = null;
        try {
            byte[] payload = JSON.writeValueAsBytes(new LanceSearch.WorkerRequest(location, input));
            var request =
                    HttpRequest.newBuilder(worker)
                            .timeout(Duration.ofSeconds(20))
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(payload))
                            .build();
            response =
                    http.sendAsync(
                            request,
                            HttpResponse.BodyHandlers.ofByteArrayConsumer(
                                    part ->
                                            part.ifPresent(
                                                    chunk -> {
                                                        if (chunk.length
                                                                > LanceSearch.MAX_REPLY_BYTES
                                                                        - bytes.size())
                                                            throw new IllegalStateException(
                                                                    "Lance worker response limit"
                                                                            + " exceeded");
                                                        bytes.writeBytes(chunk);
                                                    })));
            int status = response.get(20, TimeUnit.SECONDS).statusCode();
            if (status == 429) throw new DomainException(429, "LANCE_BUSY", "向量检索繁忙，请稍后重试");
            if (status == 422)
                throw new DomainException(422, "LANCE_INPUT_REJECTED", "向量字段、维数或数据集位置超出检索范围");
            if (status == 200) {
                T result = JSON.readValue(bytes.toByteArray(), type);
                if (result != null) return result;
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | IOException error) {
            // Internal endpoint failures share the unavailable response.
        } finally {
            if (response != null && !response.isDone()) response.cancel(true);
        }
        throw new DomainException(503, "LANCE_WORKER_UNAVAILABLE", "向量检索服务暂时不可用");
    }
}

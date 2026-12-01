package io.catalogx.plugins.swanlake;

import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderException;
import io.catalogx.spi.ProviderHealth;
import io.catalogx.spi.QueryCancellation;
import io.catalogx.spi.QueryProvider;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

public final class SwanLakeProvider implements QueryProvider {
    private final FlightQueryClient queries;
    private final String authorization;
    private final URI statusEndpoint;
    private final HttpClient client =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public SwanLakeProvider(String statusEndpoint) {
        this(statusEndpoint, "");
    }

    public SwanLakeProvider(String statusEndpoint, String flightEndpoint) {
        this(statusEndpoint, flightEndpoint, "");
    }

    public SwanLakeProvider(String statusEndpoint, String flightEndpoint, String authorization) {
        this.authorization = authorization == null ? "" : authorization;
        if (this.authorization.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid authorization");
        queries =
                flightEndpoint == null || flightEndpoint.isBlank()
                        ? null
                        : new FlightQueryClient(flightEndpoint, this.authorization);
        this.statusEndpoint =
                statusEndpoint == null || statusEndpoint.isBlank()
                        ? null
                        : URI.create(statusEndpoint);
        if (this.statusEndpoint != null
                && (!Set.of("http", "https").contains(this.statusEndpoint.getScheme())
                        || this.statusEndpoint.getHost() == null
                        || this.statusEndpoint.getUserInfo() != null)) {
            throw new IllegalArgumentException(
                    "SwanLake status endpoint must be an HTTP(S) origin without credentials");
        }
    }

    @Override
    public ProviderDescriptor descriptor() {
        return new ProviderDescriptor(
                "swanlake",
                "SwanLake",
                ProviderDescriptor.Kind.QUERY_ENGINE,
                queries == null
                        ? Set.of(ProviderDescriptor.Capability.SERVICE_HEALTH)
                        : Set.of(
                                ProviderDescriptor.Capability.SERVICE_HEALTH,
                                ProviderDescriptor.Capability.SQL_QUERY,
                                ProviderDescriptor.Capability.SQL_STREAMING),
                statusEndpoint != null || queries != null);
    }

    @Override
    public ProviderHealth probe() {
        if (statusEndpoint == null)
            return new ProviderHealth(ProviderHealth.State.DISABLED, "尚未配置查询服务状态连接", Instant.now());
        try {
            var builder =
                    HttpRequest.newBuilder(statusEndpoint.resolve("/healthz"))
                            .timeout(Duration.ofSeconds(3))
                            .GET();
            if (!authorization.isEmpty()) builder.header("Authorization", authorization);
            var request = builder.build();
            boolean healthy =
                    client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode()
                            == 200;
            return new ProviderHealth(
                    healthy ? ProviderHealth.State.AVAILABLE : ProviderHealth.State.UNREACHABLE,
                    healthy ? "状态服务可访问" : "状态服务尚未就绪",
                    Instant.now());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return new ProviderHealth(ProviderHealth.State.UNREACHABLE, "状态请求已中断", Instant.now());
        } catch (IOException error) {
            return new ProviderHealth(ProviderHealth.State.UNREACHABLE, "状态服务连接失败", Instant.now());
        }
    }

    @Override
    public java.util.Optional<EngineSnapshot> engineSnapshot() {
        if (statusEndpoint == null) return java.util.Optional.empty();
        var builder =
                HttpRequest.newBuilder(statusEndpoint.resolve("/status.json"))
                        .timeout(Duration.ofSeconds(3))
                        .GET();
        if (!authorization.isEmpty()) builder.header("Authorization", authorization);
        return java.util.Optional.of(SwanLakeStatus.read(client, builder.build()));
    }

    @Override
    public void close() {
        if (queries != null) queries.close();
        client.close();
    }

    @Override
    public StreamSummary stream(
            String scope,
            StreamRequest request,
            QueryCancellation cancellation,
            BatchConsumer consumer) {
        if (queries == null) throw new ProviderException("尚未配置 Flight SQL");
        return queries.stream(scope, request, cancellation, consumer);
    }

    @Override
    public QueryResult execute(
            String sql, int maxRows, Duration timeout, QueryCancellation cancellation) {
        if (queries == null) throw new ProviderException("尚未配置 Flight SQL 服务地址");
        return queries.execute(sql, maxRows, timeout, cancellation);
    }

    @Override
    public SessionStatus session(String scope) {
        return queries == null ? new SessionStatus(false, false, 0, 8) : queries.status(scope);
    }

    @Override
    public void closeScope(String scope) {
        if (queries != null) queries.closeScope(scope);
    }

    @Override
    public QueryResult executeScoped(
            String scope,
            String sql,
            int maxRows,
            Duration timeout,
            QueryCancellation cancellation) {
        if (queries == null) throw new ProviderException("尚未配置 Flight SQL 服务地址");
        return queries.execute(scope, sql, maxRows, timeout, cancellation);
    }
}

package io.catalogx.plugins.swanlake;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.spi.ProviderException;
import io.catalogx.spi.QueryProvider;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

final class SwanLakeStatus {
    private static final int RESPONSE_LIMIT = 2 * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();

    private SwanLakeStatus() {}

    static QueryProvider.EngineSnapshot read(HttpClient client, HttpRequest request) {
        var bytes = new ByteArrayOutputStream();
        var future =
                client.sendAsync(
                        request,
                        HttpResponse.BodyHandlers.ofByteArrayConsumer(
                                part ->
                                        part.ifPresent(
                                                chunk -> {
                                                    if (chunk.length
                                                            > RESPONSE_LIMIT - bytes.size())
                                                        throw new IllegalStateException(
                                                                "Engine status limit exceeded");
                                                    bytes.writeBytes(chunk);
                                                })));
        try {
            if (future.get(3, TimeUnit.SECONDS).statusCode() != 200)
                throw new ProviderException("Engine status unavailable");
            return parse(JSON.readTree(bytes.toByteArray()));
        } catch (InterruptedException error) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new ProviderException("Engine status interrupted");
        } catch (ExecutionException | TimeoutException | IOException error) {
            future.cancel(true);
            throw new ProviderException("Engine status unavailable");
        }
    }

    static QueryProvider.EngineSnapshot parse(JsonNode root) {
        if (root == null) throw new ProviderException("Empty engine status");
        var metrics = root.path("metrics");
        var totals = metrics.path("totals");
        var latency = metrics.path("latency").path("queries");
        return new QueryProvider.EngineSnapshot(
                number(metrics, "uptime_ms"),
                number(root.path("sessions"), "total_sessions"),
                number(totals, "queries"),
                number(totals, "errors"),
                number(totals, "slow_queries"),
                number(latency, "p95_ms"),
                number(latency, "p99_ms"),
                checkpoints(root.get("checkpoints")));
    }

    private static List<QueryProvider.EngineCheckpoint> checkpoints(JsonNode rows) {
        if (rows == null) return null;
        if (!rows.isArray()) throw new ProviderException("Invalid engine checkpoint status");
        var checkpoints = new ArrayList<QueryProvider.EngineCheckpoint>();
        for (var row : rows) {
            var database = row.path("database");
            if (!database.isTextual() || database.textValue().isBlank())
                throw new ProviderException("Invalid engine checkpoint database");
            var state = checkpointState(row.path("state").asText());
            Long timestamp =
                    row.path("last_success_at_ms").isNull()
                            ? null
                            : number(row, "last_success_at_ms");
            checkpoints.add(
                    new QueryProvider.EngineCheckpoint(database.textValue(), state, timestamp));
        }
        return checkpoints;
    }

    private static QueryProvider.CheckpointState checkpointState(String value) {
        try {
            return QueryProvider.CheckpointState.valueOf(value);
        } catch (IllegalArgumentException error) {
            throw new ProviderException("Invalid engine checkpoint state");
        }
    }

    private static long number(JsonNode object, String key) {
        var field = object.path(key);
        if (!field.isIntegralNumber() || !field.canConvertToLong() || field.longValue() < 0)
            throw new ProviderException("Invalid engine status");
        return field.longValue();
    }
}

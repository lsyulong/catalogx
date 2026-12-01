package io.catalogx.spi;

import java.time.Duration;
import java.util.List;

public interface QueryProvider extends Provider {
    interface BatchConsumer {
        void columns(List<Column> columns);

        void rows(List<List<String>> rows);
    }

    record StreamRequest(
            String sql,
            List<String> initialization,
            long maxRows,
            long maxBytes,
            int batchRows,
            Duration timeout) {
        public StreamRequest {
            initialization = List.copyOf(initialization);
        }

        @Override
        public String toString() {
            return "StreamRequest[payload=REDACTED]";
        }
    }

    record StreamSummary(long rows, long estimatedBytes, boolean truncated) {}

    default StreamSummary stream(
            String scope,
            StreamRequest request,
            QueryCancellation cancellation,
            BatchConsumer consumer) {
        throw new ProviderException("此提供方不支持有界流式结果");
    }

    record EngineSnapshot(
            long uptimeMs,
            long activeSessions,
            long queries,
            long errors,
            long slowQueries,
            long p95Ms,
            long p99Ms,
            List<EngineCheckpoint> checkpoints) {
        public EngineSnapshot {
            checkpoints = checkpoints == null ? null : List.copyOf(checkpoints);
        }

        public EngineSnapshot(
                long uptimeMs,
                long activeSessions,
                long queries,
                long errors,
                long slowQueries,
                long p95Ms,
                long p99Ms) {
            this(uptimeMs, activeSessions, queries, errors, slowQueries, p95Ms, p99Ms, null);
        }
    }

    enum CheckpointState {
        SCHEDULED,
        WAITING_FOR_LOCK,
        RUNNING,
        SUCCEEDED,
        FAILED
    }

    record EngineCheckpoint(String database, CheckpointState state, Long lastSuccessAtMs) {}

    default java.util.Optional<EngineSnapshot> engineSnapshot() {
        return java.util.Optional.empty();
    }

    record SessionStatus(boolean open, boolean busy, int openScopes, int capacity) {}

    default SessionStatus session(String scope) {
        return new SessionStatus(false, false, 0, 0);
    }

    default void closeScope(String scope) {}

    QueryResult execute(String sql, int maxRows, Duration timeout, QueryCancellation cancellation);

    default QueryResult executeScoped(
            String scope,
            String sql,
            int maxRows,
            Duration timeout,
            QueryCancellation cancellation) {
        return execute(sql, maxRows, timeout, cancellation);
    }

    record Column(String name, String type) {}

    /** Text cells preserve precision of 64-bit numbers when consumed by JavaScript. */
    record QueryResult(List<Column> columns, List<List<String>> rows, boolean truncated) {
        public QueryResult {
            columns = List.copyOf(columns);
            rows =
                    rows.stream()
                            .map(
                                    row ->
                                            java.util.Collections.unmodifiableList(
                                                    new java.util.ArrayList<>(row)))
                            .toList();
        }
    }
}

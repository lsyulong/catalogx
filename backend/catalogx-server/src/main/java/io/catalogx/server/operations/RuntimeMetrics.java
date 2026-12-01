package io.catalogx.server.operations;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;

/**
 * Bounded, low-cardinality metrics. Never uses actor IDs, SQL, URLs, cookies or query strings as
 * labels.
 */
public final class RuntimeMetrics {
    private record Key(String group, String method, int family) {}

    private static final Set<String> GROUPS =
            Set.of(
                    "assets",
                    "auth",
                    "users",
                    "workspaces",
                    "members",
                    "catalog",
                    "providers",
                    "connections",
                    "discovery",
                    "analyses",
                    "queries",
                    "execution",
                    "sync",
                    "lineage",
                    "access",
                    "audit",
                    "identities",
                    "operations");
    private static final Set<String> METHODS =
            Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD");
    private static final double[] BOUNDS = {0.05, 0.1, 0.5, 1, 5, 30};

    private static final class Histogram {
        final LongAdder count = new LongAdder(), nanos = new LongAdder();
        final LongAdder[] buckets =
                Arrays.stream(BOUNDS).mapToObj(v -> new LongAdder()).toArray(LongAdder[]::new);
    }

    private final ConcurrentMap<Key, Histogram> requests = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, LongAdder> transitions = new ConcurrentHashMap<>();

    public void request(String path, String method, int status, long nanos) {
        String group = "other";
        String[] parts = path.split("/", 5);
        if (parts.length >= 4 && parts[1].equals("api") && GROUPS.contains(parts[3]))
            group = parts[3];
        else if (path.startsWith("/health/")) group = "health";
        var h =
                requests.computeIfAbsent(
                        new Key(
                                group,
                                METHODS.contains(method) ? method : "OTHER",
                                Math.max(1, Math.min(5, status / 100))),
                        k -> new Histogram());
        h.count.increment();
        h.nanos.add(nanos);
        for (int i = 0; i < BOUNDS.length; i++)
            if (nanos <= BOUNDS[i] * 1_000_000_000) h.buckets[i].increment();
    }

    public void work(String work, String state) {
        if (!Set.of("QUERY", "EXPORT", "SYNC", "MAINTENANCE").contains(work)
                || !Set.of(
                                "QUEUED",
                                "RUNNING",
                                "READY",
                                "SUCCEEDED",
                                "FAILED",
                                "CANCELLED",
                                "INTERRUPTED")
                        .contains(state))
            throw new IllegalArgumentException("Unbounded metric label");
        transitions.computeIfAbsent(work + ":" + state, k -> new LongAdder()).increment();
    }

    public String prometheus() {
        StringBuilder out =
                new StringBuilder(
                        "# TYPE catalogx_http_requests_total counter\n"
                                + "# TYPE catalogx_http_request_duration_seconds histogram\n");
        requests.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getKey().toString()))
                .forEach(
                        entry -> {
                            var k = entry.getKey();
                            var h = entry.getValue();
                            String labels =
                                    "group=\""
                                            + k.group()
                                            + "\",method=\""
                                            + k.method()
                                            + "\",status_family=\""
                                            + k.family()
                                            + "xx\"";
                            out.append("catalogx_http_requests_total{")
                                    .append(labels)
                                    .append("} ")
                                    .append(h.count.sum())
                                    .append('\n');
                            for (int i = 0; i < BOUNDS.length; i++)
                                out.append("catalogx_http_request_duration_seconds_bucket{")
                                        .append(labels)
                                        .append(",le=\"")
                                        .append(BOUNDS[i])
                                        .append("\"} ")
                                        .append(h.buckets[i].sum())
                                        .append('\n');
                            out.append("catalogx_http_request_duration_seconds_bucket{")
                                    .append(labels)
                                    .append(",le=\"+Inf\"} ")
                                    .append(h.count.sum())
                                    .append('\n');
                            out.append("catalogx_http_request_duration_seconds_count{")
                                    .append(labels)
                                    .append("} ")
                                    .append(h.count.sum())
                                    .append('\n');
                            out.append("catalogx_http_request_duration_seconds_sum{")
                                    .append(labels)
                                    .append("} ")
                                    .append(h.nanos.sum() / 1_000_000_000.0)
                                    .append('\n');
                        });
        out.append("# TYPE catalogx_work_transitions_total counter\n");
        transitions.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(
                        e -> {
                            String[] values = e.getKey().split(":");
                            out.append("catalogx_work_transitions_total{work=\"")
                                    .append(values[0])
                                    .append("\",state=\"")
                                    .append(values[1])
                                    .append("\"} ")
                                    .append(e.getValue().sum())
                                    .append('\n');
                        });
        return out.toString();
    }
}

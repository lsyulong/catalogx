package io.catalogx.core.operations;

public interface LifecycleRepository {
    record Cleanup(long queries, long syncRuns, long operations, long versions, long audits) {}

    Cleanup prune(int historyDays, int auditDays, int batch);
}

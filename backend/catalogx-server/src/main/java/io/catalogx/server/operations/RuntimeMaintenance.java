package io.catalogx.server.operations;

import io.catalogx.core.operations.LifecycleRepository;

import org.noear.solon.annotation.*;

import java.util.concurrent.*;

public final class RuntimeMaintenance implements AutoCloseable {
    private final LifecycleRepository repository;
    private final RuntimeMetrics metrics;
    private final int historyDays, auditDays;
    private final boolean enabled;
    private final ScheduledExecutorService worker =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        var t = new Thread(r, "catalogx-lifecycle");
                        t.setDaemon(true);
                        return t;
                    });

    public RuntimeMaintenance(
            LifecycleRepository repository,
            RuntimeMetrics metrics,
            int historyDays,
            int auditDays,
            boolean enabled) {
        if (historyDays < 7 || historyDays > 3650 || auditDays < 30 || auditDays > 3650)
            throw new IllegalArgumentException("Invalid retention policy");
        this.repository = repository;
        this.metrics = metrics;
        this.historyDays = historyDays;
        this.auditDays = auditDays;
        this.enabled = enabled;
    }

    @Init
    public void start() {
        if (enabled) worker.scheduleWithFixedDelay(this::tick, 60, 300, TimeUnit.SECONDS);
    }

    public void tick() {
        try {
            repository.prune(historyDays, auditDays, 100);
            metrics.work("MAINTENANCE", "SUCCEEDED");
        } catch (RuntimeException error) {
            metrics.work("MAINTENANCE", "FAILED");
            System.getLogger(getClass().getName())
                    .log(
                            System.Logger.Level.WARNING,
                            "Lifecycle cleanup requires operator attention");
        }
    }

    public int historyDays() {
        return historyDays;
    }

    public int auditDays() {
        return auditDays;
    }

    @Destroy
    @Override
    public void close() {
        worker.shutdownNow();
    }
}

package io.catalogx.server.runtime;

import io.catalogx.core.*;
import io.catalogx.core.assets.CatalogImportService;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.sync.*;

import org.noear.solon.annotation.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One bounded scanner per process. Database leases fence abandoned workers; no upstream writes. */
public final class CatalogSyncCoordinator implements AutoCloseable {
    private final SyncRepository repository;
    private final SyncService service;
    private final CatalogRepository catalog;
    private final CatalogImportService discovery;
    private final boolean schedulerEnabled;
    private final StagedCatalogSync staged;
    private volatile Active active;

    private record Active(SyncRepository.Run run, Actor actor, long revision) {}

    private final AtomicBoolean busy = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final ExecutorService worker =
            Executors.newSingleThreadExecutor(
                    r -> {
                        var t = new Thread(r, "catalogx-sync");
                        t.setDaemon(true);
                        return t;
                    });
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        var t = new Thread(r, "catalogx-sync-schedule");
                        t.setDaemon(true);
                        return t;
                    });

    public CatalogSyncCoordinator(
            SyncRepository repository,
            SyncService service,
            CatalogRepository catalog,
            CatalogImportService discovery) {
        this(repository, service, catalog, discovery, true);
    }

    public CatalogSyncCoordinator(
            SyncRepository repository,
            SyncService service,
            CatalogRepository catalog,
            CatalogImportService discovery,
            boolean schedulerEnabled) {
        this(repository, service, catalog, discovery, schedulerEnabled, null);
    }

    public CatalogSyncCoordinator(
            SyncRepository repository,
            SyncService service,
            CatalogRepository catalog,
            CatalogImportService discovery,
            boolean schedulerEnabled,
            StagedCatalogSync staged) {
        this.staged = staged;
        this.repository = repository;
        this.service = service;
        this.catalog = catalog;
        this.discovery = discovery;
        this.schedulerEnabled = schedulerEnabled;
    }

    @Init
    public void schedule() {
        timer.scheduleWithFixedDelay(
                () -> {
                    if (schedulerEnabled) tick();
                    else recover();
                },
                10,
                10,
                TimeUnit.SECONDS);
    }

    private void recover() {
        try {
            repository.expire(Instant.now());
        } catch (RuntimeException error) {
            System.getLogger(getClass().getName())
                    .log(System.Logger.Level.WARNING, "Sync lease recovery did not complete");
        }
    }

    public SyncRepository.Run start(Actor actor, String workspace, String taskId) {
        return start(service.task(actor, workspace, taskId), actor);
    }

    private SyncRepository.Run start(SyncRepository.Task task, Actor actor) {
        if (staged != null && staged.configured(task)) return staged.start(task, actor);
        if (closed.get() || !busy.compareAndSet(false, true))
            throw new DomainException(429, "SYNC_BUSY", "已有目录扫描执行中，请稍后再试");
        SyncRepository.Run run = null;
        try {
            service.authorize(current(actor), task.workspaceId());
            run = repository.begin(task, actor);
            var started = run;
            long revision =
                    catalog.userById(actor.id()).orElseThrow(DomainException::denied).authVersion();
            active = new Active(run, actor, revision);
            worker.submit(() -> scan(task, started, actor, revision));
            return run;
        } catch (RuntimeException error) {
            busy.set(false);
            if (run != null) finish(run, actor, "INTERRUPTED", "扫描未能进入执行器");
            throw error;
        }
    }

    private Actor current(Actor actor) {
        var user =
                catalog.userById(actor.id())
                        .filter(u -> u.enabled() && u.administrator() && !u.mustChangePassword())
                        .orElseThrow(DomainException::denied);
        return new Actor(user.id(), user.displayName(), true);
    }

    private void checkpoint(
            SyncRepository.Task task,
            SyncRepository.Run run,
            Actor actor,
            long deadline,
            long revision) {
        if (closed.get()
                || Thread.currentThread().isInterrupted()
                || !repository.active(task.workspaceId(), run.id()))
            throw new CancellationException();
        if (System.nanoTime() > deadline)
            throw new DomainException(408, "SYNC_TIMEOUT", "目录扫描超过 120 秒，请拆分任务");
        service.authorize(current(actor), task.workspaceId());
        if (catalog.userById(actor.id()).orElseThrow(DomainException::denied).authVersion()
                != revision) throw new CancellationException();
    }

    private void scan(
            SyncRepository.Task task, SyncRepository.Run run, Actor actor, long revision) {
        long deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
        List<SyncRepository.External> snapshot = new ArrayList<>();
        try {
            for (String kind : task.kinds()) {
                checkpoint(task, run, actor, deadline, revision);
                var names =
                        discovery.objects(
                                actor, task.metalake(), task.catalog(), task.schema(), kind);
                if (names.size() + snapshot.size() > 500
                        || new HashSet<>(names).size() != names.size())
                    throw DomainException.invalid("单任务超过 500 项或上游返回重复标识，请拆分任务");
                for (String name : names) {
                    checkpoint(task, run, actor, deadline, revision);
                    snapshot.add(
                            discovery.inspect(
                                    actor,
                                    task.metalake(),
                                    task.catalog(),
                                    task.schema(),
                                    name,
                                    kind));
                }
            }
            checkpoint(task, run, actor, deadline, revision);
            repository.complete(task, run, actor, List.copyOf(snapshot));
        } catch (CancellationException error) {
            finish(run, actor, "CANCELLED", "扫描已取消，未确认的数据没有登记");
        } catch (RuntimeException error) {
            finish(
                    run,
                    actor,
                    closed.get() ? "CANCELLED" : "FAILED",
                    error instanceof DomainException domain
                                    && Set.of("SYNC_TIMEOUT", "INVALID_REQUEST", "ACCESS_DENIED")
                                            .contains(domain.code())
                            ? domain.getMessage()
                            : "扫描未完成，请检查目录连接、对象变动或执行身份后重试");
            if (error instanceof DomainException domain
                    && domain.code().equals("ACCESS_DENIED")
                    && task.ownerId().equals(actor.id()))
                try {
                    repository.pause(task, actor);
                } catch (RuntimeException ignored) {
                    System.getLogger(getClass().getName())
                            .log(
                                    System.Logger.Level.WARNING,
                                    "Sync identity pause requires recovery: " + task.id());
                }
        } finally {
            active = null;
            busy.set(false);
        }
    }

    private void finish(SyncRepository.Run run, Actor actor, String state, String message) {
        try {
            repository.finish(run.workspaceId(), run.id(), actor, state, message);
        } catch (RuntimeException error) {
            if (error instanceof DomainException domain && domain.status() == 409) return;
            System.getLogger(getClass().getName())
                    .log(System.Logger.Level.WARNING, "Sync state requires recovery: " + run.id());
        }
    }

    /** Also exposed for deterministic scheduler tests without starting persistent services. */
    public void tick() {
        if (closed.get()) return;
        try {
            repository.expire(Instant.now());
            if (busy.get()) return;
            for (var task : repository.due(Instant.now())) {
                var user = catalog.userById(task.ownerId());
                if (user.isEmpty()) continue;
                var actor =
                        new Actor(
                                user.get().id(),
                                user.get().displayName(),
                                user.get().administrator());
                try {
                    service.authorize(current(actor), task.workspaceId());
                } catch (DomainException error) {
                    repository.pause(task, actor);
                    continue;
                }
                try {
                    start(task, actor);
                } catch (DomainException ignored) {
                }
                break;
            }
        } catch (RuntimeException error) {
            System.getLogger(getClass().getName())
                    .log(
                            System.Logger.Level.WARNING,
                            "Catalog sync scheduler tick did not complete");
        }
    }

    public boolean busy() {
        return busy.get() || staged != null && staged.busy();
    }

    public void revokeWorkspace(String workspace, String user) {
        if (staged != null) staged.revokeWorkspace(workspace, user);
        var running = active;
        if (running != null
                && running.run().workspaceId().equals(workspace)
                && running.actor().id().equals(user))
            finish(running.run(), running.actor(), "CANCELLED", "空间权限已变更");
    }

    public void revokeActor(String id, long revision) {
        if (staged != null) staged.revokeActor(id, revision);
        var running = active;
        if (running != null && running.actor().id().equals(id) && running.revision() < revision)
            finish(running.run(), running.actor(), "CANCELLED", "账号会话已撤销，扫描已取消");
    }

    @Override
    @Destroy
    public void close() {
        closed.set(true);
        timer.shutdownNow();
        worker.shutdownNow();
        try {
            worker.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }
}

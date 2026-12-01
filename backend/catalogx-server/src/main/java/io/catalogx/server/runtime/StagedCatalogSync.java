package io.catalogx.server.runtime;

import io.catalogx.core.*;
import io.catalogx.core.connections.ConnectionService;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.sync.*;
import io.catalogx.spi.*;

import org.noear.solon.annotation.Destroy;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Resumable scans use database staging, lease renewal and executor fencing. */
public final class StagedCatalogSync implements AutoCloseable {
    private final StagedSyncRepository repository;
    private final SyncRepository sync;
    private final SyncService service;
    private final CatalogRepository catalog;
    private final ConnectionService connections;
    private final ConnectionRuntime runtime;
    private final io.catalogx.server.operations.RuntimeMetrics metrics;
    private final AtomicBoolean busy = new AtomicBoolean(), closed = new AtomicBoolean();
    private volatile Active active;

    private record Active(StagedSyncRepository.Checkpoint checkpoint, Actor actor, long revision) {}

    private final ExecutorService worker =
            Executors.newSingleThreadExecutor(
                    r -> {
                        var t = new Thread(r, "catalogx-staged-scan");
                        t.setDaemon(true);
                        return t;
                    });

    public StagedCatalogSync(
            StagedSyncRepository repository,
            SyncRepository sync,
            SyncService service,
            CatalogRepository catalog,
            ConnectionService connections,
            ConnectionRuntime runtime) {
        this(
                repository,
                sync,
                service,
                catalog,
                connections,
                runtime,
                new io.catalogx.server.operations.RuntimeMetrics());
    }

    public StagedCatalogSync(
            StagedSyncRepository repository,
            SyncRepository sync,
            SyncService service,
            CatalogRepository catalog,
            ConnectionService connections,
            ConnectionRuntime runtime,
            io.catalogx.server.operations.RuntimeMetrics metrics) {
        this.metrics = metrics;
        this.repository = repository;
        this.sync = sync;
        this.service = service;
        this.catalog = catalog;
        this.connections = connections;
        this.runtime = runtime;
    }

    public boolean configured(SyncRepository.Task task) {
        return repository.settings(task.workspaceId(), task.id()).isPresent();
    }

    public StagedSyncRepository.Settings settings(Actor actor, String workspace, String task) {
        service.task(actor, workspace, task);
        return repository.settings(workspace, task).orElseThrow(DomainException::missing);
    }

    public StagedSyncRepository.Settings settings(
            Actor actor,
            String workspace,
            String task,
            String connection,
            Integer max,
            Integer seconds,
            Long version) {
        service.task(actor, workspace, task);
        if (max == null
                || max < 1
                || max > 100000
                || seconds == null
                || seconds < 30
                || seconds > 3600
                || version == null
                || version < 0) throw DomainException.invalid("扫描预算或版本无效，最多 10 万对象，每次 30–3600 秒");
        connections.stored(actor, workspace, Checks.id(connection));
        return repository.settings(workspace, actor, task, connection, max, seconds, version);
    }

    public SyncRepository.Run start(SyncRepository.Task task, Actor actor) {
        return launch(task, null, actor);
    }

    public SyncRepository.Run resume(Actor actor, String workspace, String id) {
        var run = service.run(actor, workspace, id);
        var task = service.task(actor, workspace, run.taskId());
        return launch(task, run, actor);
    }

    private SyncRepository.Run launch(
            SyncRepository.Task task, SyncRepository.Run previous, Actor actor) {
        if (closed.get() || !busy.compareAndSet(false, true))
            throw new DomainException(429, "SYNC_BUSY", "已有分批扫描执行中");
        SyncRepository.Run run = null;
        try {
            service.authorize(actor, task.workspaceId());
            var config = settings(actor, task.workspaceId(), task.id());
            var connection =
                    connections
                            .stored(actor, task.workspaceId(), config.connectionId())
                            .connection();
            if (!connection.enabled()
                    || !connection.provider().equals("gravitino")
                    || !connection.scopeMetalake().equals(task.metalake())
                    || !connection.scopeCatalog().equals(task.catalog()))
                throw DomainException.denied();
            run = previous == null ? sync.begin(task, actor) : previous;
            var checkpoint =
                    repository.claim(
                            task, run, actor, config, connection.version(), previous != null);
            long revision =
                    catalog.userById(actor.id()).orElseThrow(DomainException::denied).authVersion();
            active = new Active(checkpoint, actor, revision);
            metrics.work("SYNC", "RUNNING");
            worker.execute(() -> scan(task, checkpoint, actor, revision));
            return sync.run(task.workspaceId(), run.id()).orElseThrow();
        } catch (RuntimeException error) {
            busy.set(false);
            if (run != null && previous == null)
                finish(task.workspaceId(), run.id(), actor, "INTERRUPTED", "执行器未领取任务，可手动恢复");
            throw error;
        }
    }

    private void fence(
            StagedSyncRepository.Checkpoint checkpoint, Actor actor, long revision, long deadline) {
        checkBudget(deadline);
        var user =
                catalog.userById(actor.id())
                        .filter(
                                u ->
                                        u.enabled()
                                                && u.administrator()
                                                && !u.mustChangePassword()
                                                && u.authVersion() == revision)
                        .orElseThrow(DomainException::denied);
        service.authorize(Actor.from(user), checkpoint.workspaceId());
        var connection =
                connections
                        .stored(actor, checkpoint.workspaceId(), checkpoint.connectionId())
                        .connection();
        if (!connection.enabled() || connection.version() != checkpoint.connectionVersion())
            throw new DomainException(409, "SCAN_CONNECTION_CHANGED", "连接已变更，请新建完整扫描");
        repository.heartbeat(checkpoint);
    }

    private void checkBudget(long deadline) {
        if (closed.get() || Thread.currentThread().isInterrupted())
            throw new CancellationException();
        if (System.nanoTime() > deadline)
            throw new DomainException(408, "SCAN_BUDGET", "本次扫描时间预算已到，可从检查点手动恢复");
    }

    private void scan(
            SyncRepository.Task task,
            StagedSyncRepository.Checkpoint checkpoint,
            Actor actor,
            long revision) {
        long deadline =
                System.nanoTime() + Duration.ofSeconds(checkpoint.timeoutSeconds()).toNanos();
        try (var lease = runtime.acquire(actor, task.workspaceId(), checkpoint.connectionId())) {
            if (!(lease.provider() instanceof InventoryProvider inventory)
                    || !(lease.provider() instanceof MetadataProvider metadata))
                throw new ProviderException("目录插件不支持完整流式清单");
            if (checkpoint.phase().equals("INVENTORY")) {
                inventory(task, checkpoint, actor, revision, deadline, inventory, false);
                fence(checkpoint, actor, revision, deadline);
                repository.inventoried(checkpoint);
            }
            if (!checkpoint.phase().equals("VERIFY"))
                readDetails(task, checkpoint, actor, revision, deadline, metadata);
            fence(checkpoint, actor, revision, deadline);
            repository.verifyStart(checkpoint);
            inventory(task, checkpoint, actor, revision, deadline, inventory, true);
            fence(checkpoint, actor, revision, deadline);
            repository.complete(checkpoint, actor);
            metrics.work("SYNC", "READY");
        } catch (CancellationException error) {
            finish(
                    task.workspaceId(),
                    checkpoint.runId(),
                    actor,
                    "INTERRUPTED",
                    "扫描器停止，可在身份和配置仍有效时从检查点恢复");
        } catch (RuntimeException error) {
            String state =
                    error instanceof DomainException d && d.code().equals("SCAN_BUDGET")
                            ? "INTERRUPTED"
                            : "FAILED";
            finish(
                    task.workspaceId(),
                    checkpoint.runId(),
                    actor,
                    state,
                    error instanceof DomainException d
                                    && Set.of(
                                                    "SCAN_BUDGET",
                                                    "SOURCE_INVENTORY_CHANGED",
                                                    "SCAN_CONNECTION_CHANGED",
                                                    "ACCESS_DENIED")
                                            .contains(d.code())
                            ? d.getMessage()
                            : "完整扫描未结束，没有生成缺失结论。请核对上游和身份后恢复或新建扫描");
        } finally {
            active = null;
            busy.set(false);
        }
    }

    private void readDetails(
            SyncRepository.Task task,
            StagedSyncRepository.Checkpoint checkpoint,
            Actor actor,
            long revision,
            long deadline,
            MetadataProvider metadata) {
        for (var names = repository.pending(checkpoint, 16);
                !names.isEmpty();
                names = repository.pending(checkpoint, 16)) {
            fence(checkpoint, actor, revision, deadline);
            var batch = new ArrayList<StagedSyncRepository.Detail>(names.size());
            long flushAfter = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            for (var id : names) {
                checkBudget(deadline);
                batch.add(
                        new StagedSyncRepository.Detail(id, load(task, checkpoint, id, metadata)));
                if (System.nanoTime() >= flushAfter) break;
            }
            fence(checkpoint, actor, revision, deadline);
            repository.details(checkpoint, batch);
        }
    }

    private void inventory(
            SyncRepository.Task task,
            StagedSyncRepository.Checkpoint checkpoint,
            Actor actor,
            long revision,
            long deadline,
            InventoryProvider provider,
            boolean verify) {
        List<StagedSyncRepository.Identifier> buffer = new ArrayList<>();
        long[] count = {0};
        for (String kind : task.kinds()) {
            fence(checkpoint, actor, revision, deadline);
            long remaining = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
            provider.identifiers(
                    task.metalake(),
                    task.catalog(),
                    task.schema(),
                    kind,
                    checkpoint.maxObjects(),
                    Duration.ofMillis(Math.min(remaining, 60000)),
                    name -> {
                        if (++count[0] > checkpoint.maxObjects())
                            throw DomainException.invalid("清单超过对象预算");
                        buffer.add(
                                new StagedSyncRepository.Identifier(
                                        kind, Checks.text(name, "资产名称", 120)));
                        if (buffer.size() == 100) {
                            fence(checkpoint, actor, revision, deadline);
                            if (verify) repository.verify(checkpoint, List.copyOf(buffer));
                            else repository.inventory(checkpoint, List.copyOf(buffer));
                            buffer.clear();
                        }
                    });
            // Flush only after the protocol adapter has confirmed the complete response envelope.
            if (!buffer.isEmpty()) {
                fence(checkpoint, actor, revision, deadline);
                if (verify) repository.verify(checkpoint, List.copyOf(buffer));
                else repository.inventory(checkpoint, List.copyOf(buffer));
                buffer.clear();
            }
        }
    }

    private static SyncRepository.External load(
            SyncRepository.Task task,
            StagedSyncRepository.Checkpoint checkpoint,
            StagedSyncRepository.Identifier identifier,
            MetadataProvider metadata) {
        String key =
                switch (identifier.kind()) {
                    case "TABLE" -> "table";
                    case "FILESET" -> "fileset";
                    case "TOPIC" -> "topic";
                    case "MODEL" -> "model";
                    case "FUNCTION" -> "function";
                    default -> throw DomainException.invalid("不支持此资产类型");
                };
        String operation =
                key.equals("function")
                        ? "getFunction"
                        : key.equals("model")
                                ? "getModel"
                                : "load" + Character.toUpperCase(key.charAt(0)) + key.substring(1);
        var reply =
                metadata.invoke(
                        new MetadataProvider.Request(
                                operation,
                                Map.of(
                                        "metalake",
                                        task.metalake(),
                                        "catalog",
                                        task.catalog(),
                                        "schema",
                                        task.schema(),
                                        key,
                                        identifier.name()),
                                Map.of(),
                                null));
        if (!(reply.document().get(key) instanceof Map<?, ?> object)
                || !identifier.name().equals(object.get("name")))
            throw new ProviderException("对象不存在或标识不匹配");
        String description =
                object.get("comment") instanceof String text ? Checks.optionalText(text, 2000) : "";
        String source =
                "gravitino+instance://"
                        + checkpoint.connectionId()
                        + "/"
                        + segment(task.metalake())
                        + "/"
                        + segment(task.catalog())
                        + "/"
                        + segment(task.schema())
                        + "/"
                        + identifier.kind().toLowerCase(Locale.ROOT)
                        + "/"
                        + segment(identifier.name());
        String qualified =
                Checks.text(
                        (identifier.kind().equals("TABLE")
                                        ? ""
                                        : identifier.kind().toLowerCase(Locale.ROOT) + ":")
                                + task.metalake()
                                + "."
                                + task.catalog()
                                + "."
                                + task.schema()
                                + "."
                                + identifier.name(),
                        "完整名称",
                        255);
        return new SyncRepository.External(
                Checks.text(source, "来源引用", 1000),
                qualified,
                identifier.name(),
                identifier.kind(),
                description);
    }

    private static String segment(String text) {
        return java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    public boolean staged(String workspace, String run) {
        return repository.checkpoint(workspace, run).isPresent();
    }

    public StagedSyncRepository.Progress progress(Actor actor, String workspace, String run) {
        service.run(actor, workspace, run);
        return repository.progress(workspace, run);
    }

    public SyncRepository.Run apply(Actor actor, String workspace, String run) {
        service.run(actor, workspace, run);
        var checkpoint =
                repository.checkpoint(workspace, run).orElseThrow(DomainException::missing);
        var connection =
                connections.stored(actor, workspace, checkpoint.connectionId()).connection();
        if (!connection.enabled() || connection.version() != checkpoint.connectionVersion())
            throw DomainException.conflict();
        return repository.apply(workspace, run, actor);
    }

    public void discard(String workspace, String run) {
        repository.discard(workspace, run);
    }

    private void finish(String workspace, String run, Actor actor, String state, String message) {
        try {
            sync.finish(workspace, run, actor, state, message);
            metrics.work("SYNC", state);
        } catch (RuntimeException error) {
            if (!(error instanceof DomainException d && d.status() == 409))
                System.getLogger(getClass().getName())
                        .log(System.Logger.Level.WARNING, "Staged scan requires recovery: " + run);
        }
    }

    public void revokeWorkspace(String workspace, String user) {
        var running = active;
        if (running != null
                && running.checkpoint().workspaceId().equals(workspace)
                && running.actor().id().equals(user))
            finish(
                    workspace,
                    running.checkpoint().runId(),
                    running.actor(),
                    "CANCELLED",
                    "空间权限已变更");
    }

    public void revokeActor(String id, long revision) {
        var running = active;
        if (running != null && running.actor().id().equals(id) && running.revision() < revision)
            finish(
                    running.checkpoint().workspaceId(),
                    running.checkpoint().runId(),
                    running.actor(),
                    "CANCELLED",
                    "账号会话已撤销");
    }

    public boolean busy() {
        return busy.get();
    }

    @Destroy
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        worker.shutdownNow();
        try {
            worker.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

package io.catalogx.server.runtime;

import io.catalogx.core.*;
import io.catalogx.core.assets.*;
import io.catalogx.core.execution.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.*;

import org.noear.solon.annotation.*;

import java.io.InputStream;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/** Single control-plane executor with durable tasks and bounded streaming artifacts. */
public final class ManagedQueryService implements AutoCloseable {
    private final ExecutionRepository repository;
    private final ExecutionProfiles profiles;
    private final CatalogRepository identities;
    private final ResultStore store;
    private final ExecutionBudget budget;
    private final io.catalogx.server.operations.RuntimeMetrics metrics;
    private final ThreadPoolExecutor workers;
    private final ScheduledExecutorService maintenance;
    private final ConcurrentMap<String, Task> tasks = new ConcurrentHashMap<>();

    public ManagedQueryService(
            ExecutionRepository repository,
            ExecutionProfiles profiles,
            CatalogRepository identities,
            ResultStore store,
            ExecutionBudget budget) {
        this(
                repository,
                profiles,
                identities,
                store,
                budget,
                new io.catalogx.server.operations.RuntimeMetrics());
    }

    public ManagedQueryService(
            ExecutionRepository repository,
            ExecutionProfiles profiles,
            CatalogRepository identities,
            ResultStore store,
            ExecutionBudget budget,
            io.catalogx.server.operations.RuntimeMetrics metrics) {
        this.metrics = metrics;
        this.repository = repository;
        this.profiles = profiles;
        this.identities = identities;
        this.store = store;
        this.budget = budget;
        workers =
                new ThreadPoolExecutor(
                        budget.concurrency(),
                        budget.concurrency(),
                        0,
                        TimeUnit.SECONDS,
                        budget.queue() == 0
                                ? new SynchronousQueue<>()
                                : new ArrayBlockingQueue<>(budget.queue()),
                        r -> {
                            var t = new Thread(r, "catalogx-managed-query");
                            t.setDaemon(true);
                            return t;
                        },
                        new ThreadPoolExecutor.AbortPolicy());
        maintenance =
                Executors.newSingleThreadScheduledExecutor(
                        r -> {
                            var t = new Thread(r, "catalogx-result-retention");
                            t.setDaemon(true);
                            return t;
                        });
    }

    @Init
    public void start() {
        repository.recover();
        maintenance.scheduleWithFixedDelay(this::clean, 60, 60, TimeUnit.SECONDS);
    }

    public ExecutionBudget budget() {
        return budget;
    }

    private void identity(Actor actor, long version) {
        if (identities
                .userById(actor.id())
                .filter(
                        u ->
                                u.enabled()
                                        && u.administrator()
                                        && !u.mustChangePassword()
                                        && u.authVersion() == version)
                .isEmpty()) throw new DomainException(401, "SESSION_REVOKED", "执行身份已失效");
    }

    public ExecutionRepository.Run submit(
            Actor actor,
            String workspace,
            String profileId,
            String sql,
            String mode,
            Long maxRows,
            long revision) {
        return submit(actor, workspace, profileId, sql, mode, maxRows, revision, List.of());
    }

    public ExecutionRepository.Run submit(
            Actor actor,
            String workspace,
            String profileId,
            String sql,
            String mode,
            Long maxRows,
            long revision,
            List<String> additional) {
        return submit(
                actor,
                workspace,
                profileId,
                sql,
                mode,
                maxRows,
                revision,
                null,
                null,
                additional == null ? List.of() : additional);
    }

    public ExecutionRepository.Run submitSemantic(
            Actor actor,
            String workspace,
            String profileId,
            long profileVersion,
            String sql,
            ExecutionRepository.SemanticSource evidence,
            long revision) {
        return submit(
                actor,
                workspace,
                profileId,
                sql,
                "PREVIEW",
                null,
                revision,
                profileVersion,
                evidence,
                List.of());
    }

    private ExecutionRepository.Run submit(
            Actor actor,
            String workspace,
            String profileId,
            String sql,
            String mode,
            Long maxRows,
            long revision,
            Long expectedProfileVersion,
            ExecutionRepository.SemanticSource evidence,
            List<String> additional) {
        profiles.authorize(actor, workspace);
        identity(actor, revision);
        var p = profiles.profile(actor, workspace, profileId);
        profiles.ready(
                actor,
                workspace,
                p.id(),
                expectedProfileVersion == null ? p.version() : expectedProfileVersion);
        var mounted = additionalProfiles(actor, workspace, p, additional);
        if (!Set.of("PREVIEW", "EXPORT").contains(mode == null ? "" : mode))
            throw DomainException.invalid("结果模式无效");
        long limit =
                maxRows == null
                        ? (mode.equals("EXPORT")
                                ? budget.exportRows()
                                : Math.min(500, budget.previewRows()))
                        : maxRows;
        if (limit < 1
                || limit > (mode.equals("EXPORT") ? budget.exportRows() : budget.previewRows()))
            throw DomainException.invalid("结果行数超过部署预算");
        String statement = Checks.text(sql, "SQL", 10000);
        String id = UUID.randomUUID().toString();
        var run =
                new ExecutionRepository.Run(
                        id,
                        workspace,
                        actor.id(),
                        p.id(),
                        p.version(),
                        revision,
                        statement,
                        mode,
                        "QUEUED",
                        "",
                        OffsetDateTime.now(),
                        "",
                        "",
                        0,
                        0,
                        limit,
                        false,
                        "",
                        0,
                        false,
                        mounted);
        repository.begin(run, actor, budget.diskArtifacts(), evidence);
        metrics.work(mode.equals("EXPORT") ? "EXPORT" : "QUERY", "QUEUED");
        var task = new Task(actor, run);
        tasks.put(id, task);
        try {
            workers.execute(() -> execute(task));
        } catch (RejectedExecutionException error) {
            tasks.remove(id);
            repository.finish(
                    workspace, id, actor, "FAILED", "执行队列已满，请稍后重试", 0, 0, false, "", null);
            throw new DomainException(429, "EXECUTION_QUEUE_FULL", "执行队列已满，请稍后重试");
        }
        return repository.run(workspace, id, actor.id()).orElseThrow(DomainException::missing);
    }

    private List<ExecutionRepository.ProfileRevision> additionalProfiles(
            Actor actor,
            String workspace,
            ExecutionRepository.Profile primary,
            List<String> additional) {
        if (additional.size() > 3) throw DomainException.invalid("一次最多联查四个来源");
        Set<String> aliases = new HashSet<>();
        aliases.add(primary.queryCatalog().toLowerCase(Locale.ROOT));
        var mounted = new ArrayList<ExecutionRepository.ProfileRevision>();
        for (String id : additional) {
            var profile = profiles.profile(actor, workspace, id);
            profiles.ready(actor, workspace, id, profile.version());
            if (!primary.queryConnectionId().equals(profile.queryConnectionId()))
                throw DomainException.invalid("联查来源必须使用同一个查询连接");
            if (!aliases.add(profile.queryCatalog().toLowerCase(Locale.ROOT)))
                throw DomainException.invalid("联查来源的查询别名必须唯一");
            mounted.add(new ExecutionRepository.ProfileRevision(profile.id(), profile.version()));
        }
        return List.copyOf(mounted);
    }

    private List<ExecutionRepository.Profile> readyProfiles(
            Actor actor, ExecutionRepository.Run run) {
        var mounted =
                new ArrayList<ExecutionRepository.Profile>(run.additionalProfiles().size() + 1);
        mounted.add(
                profiles.ready(actor, run.workspaceId(), run.profileId(), run.profileVersion()));
        for (var source : run.additionalProfiles())
            mounted.add(profiles.ready(actor, run.workspaceId(), source.id(), source.version()));
        return mounted;
    }

    private List<ExecutionRepository.Profile> fence(Task task) {
        identity(task.actor, task.run.authVersion());
        return readyProfiles(task.actor, task.run);
    }

    private void requireCurrentBatch(Task task) {
        if (task.cancellation.cancelled()) throw new ProviderException("请求已取消");
        if (!repository.canContinue(task.run)) throw new ProviderException("执行身份、配置或连接已变更");
    }

    private void execute(Task task) {
        var run = task.run;
        boolean published = false;
        boolean committed = false;
        try {
            if (task.cancellation.cancelled()
                    || !repository.start(run.workspaceId(), run.id(), task.actor)) return;
            metrics.work(run.mode().equals("EXPORT") ? "EXPORT" : "QUERY", "RUNNING");
            var mounts = fence(task);
            var profile = mounts.getFirst();
            boolean csv = run.mode().equals("EXPORT");
            long bytes = csv ? budget.exportBytes() : budget.previewBytes();
            try (var lease = profiles.acquire(task.actor, run.workspaceId(), profile);
                    var writer = store.create(run.workspaceId(), run.id(), csv, bytes)) {
                if (!(lease.provider() instanceof QueryProvider query))
                    throw new ProviderException("执行插件不可用");
                String scope = "managed-" + run.id();
                QueryProvider.StreamSummary summary;
                try {
                    summary =
                            query.stream(
                                    scope,
                                    new QueryProvider.StreamRequest(
                                            run.sql(),
                                            mounts.stream()
                                                    .map(ExecutionRepository.Profile::plan)
                                                    .toList(),
                                            run.maxRows(),
                                            bytes,
                                            budget.batchRows(),
                                            Duration.ofSeconds(budget.timeoutSeconds())),
                                    task.cancellation,
                                    new QueryProvider.BatchConsumer() {
                                        public void columns(List<QueryProvider.Column> columns) {
                                            requireCurrentBatch(task);
                                            writer.columns(columns);
                                        }

                                        public void rows(List<List<String>> rows) {
                                            requireCurrentBatch(task);
                                            writer.rows(rows);
                                        }
                                    });
                } finally {
                    query.closeScope(scope);
                }
                synchronized (task) {
                    if (task.cancellation.cancelled()) return;
                    fence(task);
                    var artifact = writer.commit();
                    committed = true;
                    published =
                            repository.finish(
                                    run.workspaceId(),
                                    run.id(),
                                    task.actor,
                                    "SUCCEEDED",
                                    summary.truncated() ? "结果达到行数或字节预算，已保留有界结果" : "",
                                    summary.rows(),
                                    artifact.bytes(),
                                    summary.truncated(),
                                    artifact.sha256(),
                                    artifact.integrityManifestSha256(),
                                    OffsetDateTime.now().plusHours(budget.retentionHours()));
                    if (published)
                        metrics.work(run.mode().equals("EXPORT") ? "EXPORT" : "QUERY", "SUCCEEDED");
                }
            }
        } catch (RuntimeException error) {
            try {
                if (repository.finish(
                        run.workspaceId(),
                        run.id(),
                        task.actor,
                        task.cancellation.cancelled() ? "CANCELLED" : "FAILED",
                        task.cancellation.cancelled() ? "客户端执行请求已取消" : "查询未完成，请核对执行配置、SQL、身份及资源预算",
                        0,
                        0,
                        false,
                        "",
                        null))
                    metrics.work(
                            run.mode().equals("EXPORT") ? "EXPORT" : "QUERY",
                            task.cancellation.cancelled() ? "CANCELLED" : "FAILED");
            } catch (RuntimeException ignored) {
                System.getLogger(getClass().getName())
                        .log(
                                System.Logger.Level.ERROR,
                                "Managed execution requires recovery: " + run.id());
            }
        } finally {
            tasks.remove(run.id());
            if (committed && !published) {
                try {
                    var persisted = repository.run(run.workspaceId(), run.id(), task.actor.id());
                    if (persisted.isPresent() && persisted.get().state().equals("SUCCEEDED"))
                        published = true;
                } catch (RuntimeException ignored) {
                    published =
                            true; /* Keep an uncertain artifact until bounded retention cleanup. */
                }
                if (!published) store.delete(run.workspaceId(), run.id());
            }
        }
    }

    public ExecutionRepository.Run get(Actor actor, String workspace, String id) {
        profiles.authorize(actor, workspace);
        return repository
                .run(workspace, Checks.id(id), actor.id())
                .orElseThrow(DomainException::missing);
    }

    public PageSlice<ExecutionRepository.Run> history(
            Actor actor, String workspace, int page, int size) {
        return history(actor, workspace, page, size, null, null);
    }

    public PageSlice<ExecutionRepository.Run> history(
            Actor actor, String workspace, int page, int size, String state, String since) {
        profiles.authorize(actor, workspace);
        AssetService.requirePage(page, size);
        if (state != null
                && !Set.of(
                                "QUEUED",
                                "RUNNING",
                                "SUCCEEDED",
                                "FAILED",
                                "CANCELLED",
                                "INTERRUPTED",
                                "EXPIRED")
                        .contains(state)) throw DomainException.invalid("任务状态无效");
        OffsetDateTime cutoff = null;
        if (since != null)
            try {
                cutoff = OffsetDateTime.parse(since);
            } catch (java.time.format.DateTimeParseException e) {
                throw DomainException.invalid("历史起始时间无效");
            }
        return repository.runs(workspace, actor.id(), page, size, state, cutoff);
    }

    public ExecutionRepository.Run cancel(Actor actor, String workspace, String id) {
        var run = get(actor, workspace, id);
        Task task = tasks.get(id);
        if (task != null) {
            synchronized (task) {
                repository.cancel(workspace, id, actor);
                task.cancellation.cancel();
            }
        } else repository.cancel(workspace, id, actor);
        return get(actor, workspace, id);
    }

    public ExecutionRepository.Run readable(Actor actor, String workspace, String id) {
        var run = get(actor, workspace, id);
        identity(actor, run.authVersion());
        readyProfiles(actor, run);
        if (!run.resultAvailable())
            throw new DomainException(410, "RESULT_UNAVAILABLE", "任务没有可读取的结果，或结果已过期");
        return run;
    }

    public QueryService.ResultPage page(
            Actor actor, String workspace, String id, int page, int size) {
        AssetService.requirePage(page, size);
        var run = readable(actor, workspace, id);
        if (!run.mode().equals("PREVIEW")) throw DomainException.invalid("导出任务请使用文件下载");
        var result =
                store.page(
                        workspace,
                        id,
                        page,
                        size,
                        run.truncated(),
                        new ResultStore.Artifact(run.byteCount(), run.sha256(), ""));
        readable(actor, workspace, id);
        return new QueryService.ResultPage(
                result.columns(),
                new PageSlice<>(result.rows(), run.rowCount(), page, size),
                result.truncated());
    }

    public InputStream download(Actor actor, String workspace, String id) {
        var run = readable(actor, workspace, id);
        if (!run.mode().equals("EXPORT")) throw DomainException.invalid("此任务不是 CSV 导出");
        var artifact =
                new ResultStore.Artifact(
                        run.byteCount(),
                        run.sha256(),
                        repository.resultManifestSha256(workspace, id));
        var input = store.openCsv(workspace, id, artifact);
        try {
            readable(actor, workspace, id);
            identities.recordEvent(
                    workspace, actor, "RESULT_DOWNLOAD_STARTED", id, "开始读取已授权的持久导出文件");
            return input;
        } catch (RuntimeException error) {
            try {
                input.close();
            } catch (java.io.IOException ignored) {
            }
            throw error;
        }
    }

    public void requireDownloadAccess(ExecutionRepository.Run run) {
        if (!OffsetDateTime.parse(run.expiresAt()).isAfter(OffsetDateTime.now()))
            throw new DomainException(410, "RESULT_UNAVAILABLE", "结果已过期");
        if (!repository.canContinue(run)) throw DomainException.denied();
    }

    public void revokeWorkspace(String workspace, String actor) {
        for (var task : tasks.values())
            if (task.run.workspaceId().equals(workspace) && task.actor.id().equals(actor))
                cancelTask(task);
    }

    public void revokeActor(String actor, long revision) {
        for (var task : tasks.values())
            if (task.actor.id().equals(actor) && task.run.authVersion() < revision)
                cancelTask(task);
    }

    public void revokeProfile(String workspace, String profile) {
        for (var task : tasks.values())
            if (task.run.workspaceId().equals(workspace)
                    && (task.run.profileId().equals(profile)
                            || task.run.additionalProfiles().stream()
                                    .anyMatch(source -> source.id().equals(profile))))
                cancelTask(task);
    }

    private void cancelTask(Task task) {
        synchronized (task) {
            task.cancellation.cancel();
            repository.finish(
                    task.run.workspaceId(),
                    task.run.id(),
                    task.actor,
                    "CANCELLED",
                    "执行权限已撤销",
                    0,
                    0,
                    false,
                    "",
                    null);
        }
    }

    private void clean() {
        try {
            for (var run : repository.expired(100)) {
                store.delete(run.workspaceId(), run.id());
                repository.expire(run.workspaceId(), run.id());
            }
            store.sweep(Instant.now().minus(Duration.ofHours(budget.retentionHours() + 1)));
        } catch (RuntimeException error) {
            System.getLogger(getClass().getName())
                    .log(System.Logger.Level.WARNING, "Result retention requires attention");
        }
    }

    public Map<String, Integer> metrics() {
        return Map.of(
                "active",
                workers.getActiveCount(),
                "queued",
                workers.getQueue().size(),
                "tracked",
                tasks.size());
    }

    @Destroy
    @Override
    public void close() {
        maintenance.shutdownNow();
        for (var task : tasks.values()) cancelTask(task);
        workers.shutdownNow();
        try {
            workers.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class Task {
        final Actor actor;
        final ExecutionRepository.Run run;
        final QueryCancellation cancellation = new QueryCancellation();

        Task(Actor actor, ExecutionRepository.Run run) {
            this.actor = actor;
            this.run = run;
        }
    }
}

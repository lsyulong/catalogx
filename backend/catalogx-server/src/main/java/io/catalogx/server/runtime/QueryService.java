package io.catalogx.server.runtime;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.analysis.AnalysisRepository;
import io.catalogx.core.assets.AssetService;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.*;

import org.noear.solon.annotation.Destroy;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * Single-instance query coordination. Durable history is separate from bounded ephemeral results.
 */
public final class QueryService implements AutoCloseable {
    private final ProviderRegistry providers;
    private final AccessService access;
    private final AnalysisRepository repository;
    private final CatalogRepository identities;
    private final ConcurrentMap<String, String> knownScopes = new ConcurrentHashMap<>();
    private final Set<String> revokedScopes = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<String, Job> jobs = new ConcurrentHashMap<>();
    private final Set<String> activeScopes = ConcurrentHashMap.newKeySet();
    private final Semaphore slots = new Semaphore(2);
    private final ExecutorService workers =
            Executors.newFixedThreadPool(
                    2,
                    r -> {
                        Thread thread = new Thread(r, "catalogx-query");
                        thread.setDaemon(true);
                        return thread;
                    });

    public QueryService(
            ProviderRegistry providers,
            AccessService access,
            AnalysisRepository repository,
            CatalogRepository identities) {
        this.providers = providers;
        this.access = access;
        this.repository = repository;
        this.identities = identities;
    }

    public Execution submit(Actor actor, String workspace, String sql, int limit) {
        return submit(
                actor,
                workspace,
                sql,
                limit,
                identities.userById(actor.id()).orElseThrow(DomainException::denied).authVersion());
    }

    private void credential(Actor actor, long revision) {
        if (identities
                .userById(actor.id())
                .filter(
                        u ->
                                u.enabled()
                                        && u.administrator()
                                        && !u.mustChangePassword()
                                        && u.authVersion() == revision)
                .isEmpty()) throw new DomainException(401, "SESSION_REVOKED", "登录或执行身份已失效");
    }

    public synchronized Execution submit(
            Actor actor, String workspace, String sql, int limit, long revision) {
        authorize(actor, workspace);
        credential(actor, revision);
        String statement = Checks.text(sql, "SQL", 10000);
        if (limit < 1 || limit > 1000) throw DomainException.invalid("结果上限须为 1–1000 行");
        QueryProvider provider = provider();
        for (var stale : revokedScopes) closeScope(provider, stale);
        expire();
        if (!slots.tryAcquire()) throw new DomainException(429, "QUERY_BUSY", "已有两项查询正在执行，请稍后再试");
        String scope = scope(actor, workspace);
        if (!activeScopes.add(scope)) {
            slots.release();
            throw new DomainException(429, "SESSION_BUSY", "当前账号在此空间已有查询正在执行");
        }
        Job job = new Job(UUID.randomUUID().toString(), actor, workspace, revision);
        boolean persisted = false;
        try {
            if (jobs.size() >= 32)
                throw new DomainException(429, "RESULT_CAPACITY", "临时结果已达上限，请等待过期后重试");
            repository.beginRun(
                    new AnalysisRepository.Run(
                            job.id,
                            workspace,
                            actor.id(),
                            statement,
                            limit,
                            "RUNNING",
                            job.started,
                            null,
                            0,
                            false,
                            ""),
                    actor);
            persisted = true;
            jobs.put(job.id, job);
            workers.submit(() -> execute(job, provider, statement, limit));
            return view(job);
        } catch (RuntimeException error) {
            activeScopes.remove(scope);
            jobs.remove(job.id);
            slots.release();
            if (persisted) finishQuietly(job, "FAILED", 0, false, "查询未能进入执行器");
            throw error;
        }
    }

    private QueryProvider provider() {
        return providers
                .find("swanlake")
                .filter(
                        p ->
                                p.descriptor()
                                        .capabilities()
                                        .contains(ProviderDescriptor.Capability.SQL_QUERY))
                .filter(QueryProvider.class::isInstance)
                .map(QueryProvider.class::cast)
                .orElseThrow(
                        () ->
                                new DomainException(
                                        503, "QUERY_UNAVAILABLE", "尚未配置 Flight SQL 查询服务"));
    }

    private void execute(Job job, QueryProvider provider, String sql, int limit) {
        try {
            credential(job.actor, job.revision);
            authorize(job.actor, job.workspace);
            knownScopes.put(job.providerScope, job.actor.id());
            var result =
                    provider.executeScoped(
                            job.providerScope,
                            sql,
                            limit,
                            Duration.ofSeconds(15),
                            job.cancellation);
            synchronized (job) {
                if (!job.state.equals("RUNNING")) return;
                credential(job.actor, job.revision);
                authorize(job.actor, job.workspace);
                Instant finished = Instant.now();
                if (!repository.finishRun(
                        job.workspace,
                        job.id,
                        job.actor,
                        "SUCCEEDED",
                        result.rows().size(),
                        result.truncated(),
                        "",
                        finished)) throw DomainException.conflict();
                job.result = result;
                job.state = "SUCCEEDED";
                job.finished = finished;
            }
        } catch (RuntimeException error) {
            synchronized (job) {
                if (job.state.equals("RUNNING")) {
                    job.state = "FAILED";
                    job.finished = Instant.now();
                    job.message =
                            error instanceof ProviderException
                                    ? error.getMessage()
                                    : "查询未完成，请联系管理员";
                    finishQuietly(job, "FAILED", 0, false, job.message);
                }
            }
        } finally {
            activeScopes.remove(scope(job.actor, job.workspace));
            try {
                if (revokedScopes.contains(job.providerScope))
                    closeScope(provider, job.providerScope);
                if (!provider.session(job.providerScope).open()) {
                    knownScopes.remove(job.providerScope);
                    revokedScopes.remove(job.providerScope);
                }
            } finally {
                slots.release();
            }
        }
    }

    private void finishQuietly(
            Job job, String state, int count, boolean truncated, String message) {
        try {
            repository.finishRun(
                    job.workspace,
                    job.id,
                    job.actor,
                    state,
                    count,
                    truncated,
                    message,
                    Instant.now());
        } catch (RuntimeException error) {
            System.getLogger(QueryService.class.getName())
                    .log(System.Logger.Level.ERROR, "Query state requires recovery: " + job.id);
        }
    }

    public Execution get(Actor actor, String workspace, String id) {
        Job job = find(actor, workspace, id);
        if (job != null) return view(job);
        var run = record(actor, workspace, id);
        if (run.state().equals("RUNNING")) {
            repository.finishRun(
                    workspace, id, actor, "INTERRUPTED", 0, false, "执行进程已结束，请重新执行", Instant.now());
            run = record(actor, workspace, id);
        }
        return historical(run);
    }

    public Execution cancel(Actor actor, String workspace, String id) {
        Job job = find(actor, workspace, id);
        if (job == null) {
            var run = record(actor, workspace, id);
            if (run.state().equals("RUNNING"))
                repository.finishRun(
                        workspace,
                        id,
                        actor,
                        "CANCELLED",
                        0,
                        false,
                        "客户端执行进程不可用，已记录取消",
                        Instant.now());
            return historical(record(actor, workspace, id));
        }
        synchronized (job) {
            if (job.state.equals("RUNNING")) {
                Instant finished = Instant.now();
                if (!repository.finishRun(
                        workspace, id, actor, "CANCELLED", 0, false, "已取消客户端查询请求", finished))
                    throw DomainException.conflict();
                job.state = "CANCELLED";
                job.message = "已取消客户端查询请求";
                job.finished = finished;
                cancelRequest(job);
            }
            return view(job);
        }
    }

    public ResultPage results(Actor actor, String workspace, String id, int page, int size) {
        AssetService.requirePage(page, size);
        Job job = result(actor, workspace, id);
        synchronized (job) {
            int from = Math.min((page - 1) * size, job.result.rows().size());
            int to = Math.min(from + size, job.result.rows().size());
            return new ResultPage(
                    job.result.columns(),
                    new PageSlice<>(
                            job.result.rows().subList(from, to),
                            job.result.rows().size(),
                            page,
                            size),
                    job.result.truncated());
        }
    }

    public String csv(Actor actor, String workspace, String id) {
        Job job = result(actor, workspace, id);
        synchronized (job) {
            return CsvExport.write(job.result);
        }
    }

    private Job result(Actor actor, String workspace, String id) {
        Job job = find(actor, workspace, id);
        if (job == null) {
            record(actor, workspace, id);
            throw new DomainException(410, "RESULT_EXPIRED", "临时结果已过期或进程已重启，查询历史仍可查看");
        }
        synchronized (job) {
            if (!job.state.equals("SUCCEEDED")) throw DomainException.conflict();
        }
        return job;
    }

    private void authorize(Actor actor, String workspace) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
    }

    private Job find(Actor actor, String workspace, String id) {
        authorize(actor, workspace);
        expire();
        Job job = jobs.get(Checks.id(id));
        if (job != null && (!job.workspace.equals(workspace) || !job.actor.id().equals(actor.id())))
            throw DomainException.missing();
        return job;
    }

    private AnalysisRepository.Run record(Actor actor, String workspace, String id) {
        return repository.run(workspace, id, actor.id()).orElseThrow(DomainException::missing);
    }

    private void expire() {
        jobs.values()
                .removeIf(
                        job ->
                                job.finished != null
                                        && job.finished.isBefore(Instant.now().minusSeconds(300)));
    }

    private static String scope(Actor actor, String workspace) {
        return actor.id() + ":" + workspace;
    }

    public synchronized QueryProvider.SessionStatus session(
            Actor actor, String workspace, boolean release, long revision) {
        authorize(actor, workspace);
        credential(actor, revision);
        var provider = provider();
        String scope = scope(actor, workspace) + ":" + revision;
        if (release) {
            if (activeScopes.contains(scope(actor, workspace))) throw DomainException.conflict();
            try {
                provider.closeScope(scope);
                knownScopes.remove(scope);
                revokedScopes.remove(scope);
            } catch (ProviderException error) {
                throw new DomainException(409, "SESSION_BUSY", error.getMessage());
            }
        }
        return provider.session(scope);
    }

    private static Execution view(Job job) {
        synchronized (job) {
            return new Execution(
                    job.id,
                    job.state,
                    job.started,
                    job.finished,
                    job.result == null ? 0 : job.result.rows().size(),
                    job.result != null && job.result.truncated(),
                    job.message,
                    job.result != null && job.state.equals("SUCCEEDED"),
                    job.result == null ? null : job.finished.plusSeconds(300));
        }
    }

    private static Execution historical(AnalysisRepository.Run run) {
        return new Execution(
                run.id(),
                run.state(),
                run.startedAt(),
                run.finishedAt(),
                run.rowCount(),
                run.truncated(),
                run.message(),
                false,
                null);
    }

    private static void cancelRequest(Job job) {
        try {
            job.cancellation.cancel();
        } catch (RuntimeException error) {
            System.getLogger(QueryService.class.getName())
                    .log(
                            System.Logger.Level.WARNING,
                            "Query cancellation callback did not complete: " + job.id);
        }
    }

    public synchronized void revokeActor(String actorId, long newRevision) {
        for (var job : jobs.values())
            if (job.actor.id().equals(actorId) && job.revision < newRevision) {
                synchronized (job) {
                    if (job.state.equals("RUNNING")) {
                        job.state = "CANCELLED";
                        job.finished = Instant.now();
                        job.message = "账号会话已撤销";
                        cancelRequest(job);
                        finishQuietly(job, "CANCELLED", 0, false, job.message);
                    }
                    job.result = null;
                    jobs.remove(job.id);
                }
            }
        providers
                .find("swanlake")
                .filter(QueryProvider.class::isInstance)
                .map(QueryProvider.class::cast)
                .ifPresent(
                        provider -> {
                            for (var scope : knownScopes.keySet())
                                if (java.util.Objects.equals(knownScopes.get(scope), actorId)
                                        && Long.parseLong(
                                                        scope.substring(scope.lastIndexOf(':') + 1))
                                                < newRevision) {
                                    revokedScopes.add(scope);
                                    closeScope(provider, scope);
                                }
                        });
    }

    public synchronized void revokeWorkspace(String workspace, String actorId) {
        for (var job : jobs.values())
            if (job.workspace.equals(workspace) && job.actor.id().equals(actorId)) {
                synchronized (job) {
                    if (job.state.equals("RUNNING")) {
                        job.state = "CANCELLED";
                        job.finished = Instant.now();
                        job.message = "空间权限已变更";
                        cancelRequest(job);
                        finishQuietly(job, "CANCELLED", 0, false, job.message);
                    }
                    job.result = null;
                    jobs.remove(job.id);
                }
            }
        providers
                .find("swanlake")
                .filter(QueryProvider.class::isInstance)
                .map(QueryProvider.class::cast)
                .ifPresent(
                        provider -> {
                            for (var key : knownScopes.keySet())
                                if (key.startsWith(actorId + ":" + workspace + ":")) {
                                    revokedScopes.add(key);
                                    closeScope(provider, key);
                                }
                        });
    }

    private void closeScope(QueryProvider provider, String scope) {
        try {
            provider.closeScope(scope);
            knownScopes.remove(scope);
            revokedScopes.remove(scope);
        } catch (RuntimeException ignored) {
            /* Cleanup is retried after cancellation and on the next submission. */
        }
    }

    @Destroy
    public void close() {
        jobs.values()
                .forEach(
                        job -> {
                            synchronized (job) {
                                if (job.state.equals("RUNNING")) {
                                    job.state = "CANCELLED";
                                    cancelRequest(job);
                                    finishQuietly(job, "CANCELLED", 0, false, "平台关闭，客户端查询已取消");
                                }
                            }
                        });
        workers.shutdownNow();
        try {
            workers.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
        jobs.clear();
    }

    public java.util.Map<String, Integer> metrics() {
        return java.util.Map.of(
                "active",
                activeScopes.size(),
                "cached",
                jobs.size(),
                "sessions",
                knownScopes.size());
    }

    public record Execution(
            String id,
            String state,
            Instant startedAt,
            Instant finishedAt,
            int rowCount,
            boolean truncated,
            String message,
            boolean resultAvailable,
            Instant expiresAt) {}

    public record ResultPage(
            List<QueryProvider.Column> columns, PageSlice<List<String>> data, boolean truncated) {}

    private static final class Job {
        final String id;
        final Actor actor;
        final String workspace;
        final Instant started = Instant.now();
        final QueryCancellation cancellation = new QueryCancellation();
        final long revision;
        final String providerScope;
        volatile Instant finished;
        String state = "RUNNING";
        String message = "";
        QueryProvider.QueryResult result;

        Job(String id, Actor actor, String workspace, long revision) {
            this.revision = revision;
            this.providerScope = scope(actor, workspace) + ":" + revision;
            this.id = id;
            this.actor = actor;
            this.workspace = workspace;
        }
    }
}

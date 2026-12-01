package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.analysis.AnalysisRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.workspace.Workspace;
import io.catalogx.spi.*;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

class QueryServiceTest {
    private final Actor admin = new Actor("admin", "Admin", true);
    private final java.util.concurrent.atomic.AtomicLong revision =
            new java.util.concurrent.atomic.AtomicLong();
    private final List<String> scopes = new CopyOnWriteArrayList<>();
    private final Set<String> liveScopes = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean member = new AtomicBoolean(true);
    private final List<String> events = new CopyOnWriteArrayList<>();
    private final Map<String, AnalysisRepository.Run> runs = new ConcurrentHashMap<>();
    private final AnalysisRepository history =
            (AnalysisRepository)
                    Proxy.newProxyInstance(
                            AnalysisRepository.class.getClassLoader(),
                            new Class<?>[] {AnalysisRepository.class},
                            (proxy, method, args) -> {
                                if (method.getName().equals("beginRun")) {
                                    var run = (AnalysisRepository.Run) args[0];
                                    runs.put(run.id(), run);
                                    events.add("QUERY_SUBMITTED");
                                    return null;
                                }
                                if (method.getName().equals("run"))
                                    return Optional.ofNullable(runs.get(args[1]))
                                            .filter(
                                                    r ->
                                                            r.workspaceId().equals(args[0])
                                                                    && r.actorId().equals(args[2]));
                                if (method.getName().equals("finishRun")) {
                                    synchronized (runs) {
                                        var run = runs.get(args[1]);
                                        if (run == null || !run.state().equals("RUNNING"))
                                            return false;
                                        String state = (String) args[3];
                                        runs.put(
                                                run.id(),
                                                new AnalysisRepository.Run(
                                                        run.id(),
                                                        run.workspaceId(),
                                                        run.actorId(),
                                                        run.sql(),
                                                        run.maxRows(),
                                                        state,
                                                        run.startedAt(),
                                                        (Instant) args[7],
                                                        (int) args[4],
                                                        (boolean) args[5],
                                                        (String) args[6]));
                                        events.add("QUERY_" + state);
                                        return true;
                                    }
                                }
                                throw new UnsupportedOperationException(method.getName());
                            });
    private final CatalogRepository repository =
            (CatalogRepository)
                    Proxy.newProxyInstance(
                            CatalogRepository.class.getClassLoader(),
                            new Class<?>[] {CatalogRepository.class},
                            (proxy, method, args) -> {
                                if (method.getName().equals("userById"))
                                    return Optional.of(
                                            new io.catalogx.core.identity.UserAccount(
                                                    (String) args[0],
                                                    "test",
                                                    "Admin",
                                                    "test-only",
                                                    true,
                                                    true,
                                                    0,
                                                    revision.get(),
                                                    false));
                                if (method.getName().equals("role"))
                                    return member.get() && args[0].equals("space")
                                            ? Optional.of(Workspace.Role.OWNER)
                                            : Optional.empty();
                                if (method.getName().equals("recordEvent")) {
                                    events.add((String) args[2]);
                                    return null;
                                }
                                throw new UnsupportedOperationException(method.getName());
                            });

    @FunctionalInterface
    interface Runner {
        QueryProvider.QueryResult run(QueryCancellation cancellation);
    }

    private QueryService service(Runner runner) {
        var registry = new DefaultProviderRegistry();
        registry.register(
                new QueryProvider() {
                    @Override
                    public ProviderDescriptor descriptor() {
                        return new ProviderDescriptor(
                                "swanlake",
                                "SwanLake",
                                ProviderDescriptor.Kind.QUERY_ENGINE,
                                Set.of(ProviderDescriptor.Capability.SQL_QUERY),
                                true);
                    }

                    @Override
                    public ProviderHealth probe() {
                        return new ProviderHealth(
                                ProviderHealth.State.AVAILABLE, "test", Instant.now());
                    }

                    @Override
                    public QueryResult executeScoped(
                            String scope,
                            String sql,
                            int limit,
                            Duration timeout,
                            QueryCancellation cancellation) {
                        scopes.add(scope);
                        liveScopes.add(scope);
                        return runner.run(cancellation);
                    }

                    @Override
                    public SessionStatus session(String scope) {
                        return new SessionStatus(
                                liveScopes.contains(scope), false, liveScopes.size(), 8);
                    }

                    @Override
                    public void closeScope(String scope) {
                        liveScopes.remove(scope);
                    }

                    @Override
                    public QueryResult execute(
                            String sql,
                            int limit,
                            Duration timeout,
                            QueryCancellation cancellation) {
                        return runner.run(cancellation);
                    }
                });
        return new QueryService(registry, new AccessService(repository), history, repository);
    }

    private QueryService.Execution await(QueryService service, String id) throws Exception {
        return await(service, admin, id);
    }

    private QueryService.Execution await(QueryService service, Actor actor, String id)
            throws Exception {
        for (int i = 0; i < 100; i++) {
            var job = service.get(actor, "space", id);
            if (!job.state().equals("RUNNING")) return job;
            Thread.sleep(10);
        }
        throw new AssertionError("Query did not finish");
    }

    @Test
    void resultsArePagedAndAccessIsRecheckedAfterRoleRevocation() throws Exception {
        var service =
                service(
                        c ->
                                new QueryProvider.QueryResult(
                                        List.of(new QueryProvider.Column("x", "int")),
                                        List.of(
                                                List.of("1"),
                                                List.of("2"),
                                                Collections.singletonList(null)),
                                        false));
        try {
            String id = service.submit(admin, "space", "SELECT fixture", 10).id();
            assertEquals("SUCCEEDED", await(service, id).state());
            assertNull(
                    service.results(admin, "space", id, 2, 2).data().items().getFirst().getFirst());
            assertEquals(3, service.results(admin, "space", id, 1, 2).data().total());
            assertEquals(List.of("QUERY_SUBMITTED", "QUERY_SUCCEEDED"), events);
            assertThrows(
                    DomainException.class,
                    () -> service.get(new Actor("someone", "Other", true), "space", id));
            member.set(false);
            assertEquals(
                    403,
                    assertThrows(DomainException.class, () -> service.get(admin, "space", id))
                            .status());
        } finally {
            service.close();
        }
    }

    @Test
    void concurrencyIsBoundedAndCancellationCannotPublishLateSuccess() throws Exception {
        var entered = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var service =
                service(
                        c -> {
                            c.attach(release::countDown);
                            entered.countDown();
                            try {
                                release.await(3, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return new QueryProvider.QueryResult(List.of(), List.of(), false);
                        });
        try {
            String first = service.submit(admin, "space", "SELECT slow", 10).id();
            Actor other = new Actor("other-admin", "Other", true);
            String second = service.submit(other, "space", "SELECT slow", 10).id();
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            assertEquals(
                    429,
                    assertThrows(
                                    DomainException.class,
                                    () -> service.submit(admin, "space", "SELECT extra", 10))
                            .status());
            assertEquals("CANCELLED", service.cancel(admin, "space", first).state());
            await(service, other, second);
            assertEquals("CANCELLED", service.get(admin, "space", first).state());
            assertEquals(1, events.stream().filter("QUERY_CANCELLED"::equals).count());
        } finally {
            release.countDown();
            service.close();
        }
    }

    @Test
    void durableHistorySurvivesCoordinatorRestartButResultsExpire() throws Exception {
        String id;
        try (var first = service(c -> new QueryProvider.QueryResult(List.of(), List.of(), false))) {
            id = first.submit(admin, "space", "SELECT 1", 10).id();
            assertTrue(await(first, id).resultAvailable());
        }
        var second =
                service(
                        c -> {
                            throw new AssertionError("History must not execute SQL");
                        });
        try {
            assertEquals("SUCCEEDED", second.get(admin, "space", id).state());
            assertFalse(second.get(admin, "space", id).resultAvailable());
            assertEquals(
                    410,
                    assertThrows(
                                    DomainException.class,
                                    () -> second.results(admin, "space", id, 1, 20))
                            .status());
            String orphan = UUID.randomUUID().toString();
            history.beginRun(
                    new AnalysisRepository.Run(
                            orphan,
                            "space",
                            admin.id(),
                            "SELECT interrupted",
                            10,
                            "RUNNING",
                            Instant.now(),
                            null,
                            0,
                            false,
                            ""),
                    admin);
            assertEquals("INTERRUPTED", second.get(admin, "space", orphan).state());
        } finally {
            second.close();
        }
    }

    @Test
    void revokingCredentialsCancelsRunningJobsAndCreatesIndependentQueryScopes() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var service =
                service(
                        c -> {
                            c.attach(release::countDown);
                            entered.countDown();
                            try {
                                release.await(2, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return new QueryProvider.QueryResult(List.of(), List.of(), false);
                        })) {
            String id = service.submit(admin, "space", "SELECT slow", 1, 0).id();
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            revision.set(1);
            service.revokeActor(admin.id(), 1);
            assertEquals("CANCELLED", service.get(admin, "space", id).state());
            assertEquals(
                    401,
                    assertThrows(
                                    DomainException.class,
                                    () -> service.submit(admin, "space", "SELECT stale", 1, 0))
                            .status());
            for (int i = 0; i < 100 && !liveScopes.isEmpty(); i++) Thread.sleep(10);
            String fresh = null;
            for (int i = 0; i < 100 && fresh == null; i++) {
                try {
                    fresh = service.submit(admin, "space", "SELECT fresh", 1, 1).id();
                } catch (DomainException busy) {
                    if (busy.status() != 429) throw busy;
                    Thread.sleep(10);
                }
            }
            assertNotNull(fresh);
            assertEquals("SUCCEEDED", await(service, fresh).state());
            assertTrue(scopes.contains("admin:space:0"));
            assertTrue(scopes.contains("admin:space:1"));
            assertFalse(liveScopes.contains("admin:space:0"));
        } finally {
            release.countDown();
        }
    }

    @Test
    void credentialRevisionFenceRejectsLateResultsEvenIfCleanupEventWasMissed() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var service =
                service(
                        c -> {
                            entered.countDown();
                            try {
                                release.await(2, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return new QueryProvider.QueryResult(List.of(), List.of(), false);
                        })) {
            String id = service.submit(admin, "space", "SELECT stale", 1, 0).id();
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            revision.set(1);
            release.countDown();
            assertEquals("FAILED", await(service, id).state());
            assertFalse(service.get(admin, "space", id).resultAvailable());
        } finally {
            release.countDown();
        }
    }

    @Test
    void aFailedCancellationCallbackCannotPreventCredentialRevocation() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var service =
                service(
                        c -> {
                            c.attach(
                                    () -> {
                                        throw new IllegalStateException(
                                                "fixture cancellation failure");
                                    });
                            entered.countDown();
                            try {
                                release.await(2, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return new QueryProvider.QueryResult(List.of(), List.of(), false);
                        })) {
            String id = service.submit(admin, "space", "SELECT blocked", 1, 0).id();
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            revision.set(1);
            assertDoesNotThrow(() -> service.revokeActor(admin.id(), 1));
            assertEquals("CANCELLED", service.get(admin, "space", id).state());
            release.countDown();
        } finally {
            release.countDown();
        }
    }

    @Test
    void ordinaryOwnersCannotUsePlatformServiceCredentials() {
        var service =
                service(
                        c -> {
                            throw new AssertionError("Must not execute");
                        });
        try {
            assertEquals(
                    403,
                    assertThrows(
                                    DomainException.class,
                                    () ->
                                            service.submit(
                                                    new Actor("member", "Owner", false),
                                                    "space",
                                                    "SELECT 1",
                                                    10))
                            .status());
        } finally {
            service.close();
        }
    }
}

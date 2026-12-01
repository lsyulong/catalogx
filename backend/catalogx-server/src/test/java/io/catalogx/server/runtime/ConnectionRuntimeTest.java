package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.connections.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.workspace.Workspace;
import io.catalogx.spi.*;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

class ConnectionRuntimeTest {
    private static final Actor ADMIN = new Actor("admin", "Admin", true);

    static ConnectionRuntime runtime(Provider a, Provider b) {
        var roles =
                CatalogRepository.class.cast(
                        Proxy.newProxyInstance(
                                CatalogRepository.class.getClassLoader(),
                                new Class<?>[] {CatalogRepository.class},
                                (proxy, method, args) -> Optional.of(Workspace.Role.OWNER)));
        var records =
                ConnectionRepository.class.cast(
                        Proxy.newProxyInstance(
                                ConnectionRepository.class.getClassLoader(),
                                new Class<?>[] {ConnectionRepository.class},
                                (proxy, method, args) ->
                                        Optional.of(
                                                new ConnectionRepository.Stored(
                                                        new ConnectionRepository.Connection(
                                                                (String) args[1],
                                                                (String) args[0],
                                                                (String) args[1],
                                                                "gravitino",
                                                                "http://127.0.0.1:8090",
                                                                "",
                                                                "lake",
                                                                "source",
                                                                true,
                                                                false,
                                                                0,
                                                                0),
                                                        ""))));
        var registry = new DefaultProviderRegistry();
        registry.registerFactory(
                new ProviderFactory() {
                    public String type() {
                        return "gravitino";
                    }

                    public Optional<ConnectionType> connectionType() {
                        return Optional.of(
                                new ConnectionType(
                                        type(),
                                        "Fixture",
                                        ProviderDescriptor.Kind.CATALOG,
                                        ConnectionType.Protocol.HTTP,
                                        false,
                                        true,
                                        Set.of()));
                    }

                    public Provider open(Settings settings) {
                        return settings.id().equals("first") ? a : b;
                    }
                });
        return new ConnectionRuntime(
                new ConnectionService(
                        records, null, new AccessService(roles), registry, "127.0.0.1"),
                registry);
    }

    static Provider provider(Runnable close) {
        return new Provider() {
            public ProviderDescriptor descriptor() {
                return new ProviderDescriptor(
                        "gravitino",
                        "fixture",
                        ProviderDescriptor.Kind.CATALOG,
                        Set.of(ProviderDescriptor.Capability.SERVICE_HEALTH),
                        true);
            }

            public ProviderHealth probe() {
                return new ProviderHealth(ProviderHealth.State.AVAILABLE, "", Instant.now());
            }

            public void close() {
                close.run();
            }
        };
    }

    static void open(ConnectionRuntime runtime, String space, String name) {
        try (var ignored = runtime.acquire(ADMIN, space, name)) {}
    }

    @Test
    void slowCloseDoesNotBlockCachedAcquireInAnotherWorkspace() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var attempt = new CountDownLatch(1);
        var blocking =
                provider(
                        () -> {
                            entered.countDown();
                            try {
                                if (!release.await(5, TimeUnit.SECONDS))
                                    throw new AssertionError("fixture timeout");
                            } catch (InterruptedException e) {
                                throw new AssertionError(e);
                            }
                        });
        try (var runtime = runtime(blocking, provider(() -> {}));
                var pool = Executors.newFixedThreadPool(2)) {
            open(runtime, "space-a", "first");
            open(runtime, "space-b", "second");
            var retirement = pool.submit(() -> runtime.invalidate("space-a", "first"));
            if (!entered.await(2, TimeUnit.SECONDS))
                throw new AssertionError("retirement not started");
            var unrelated =
                    pool.submit(
                            () -> {
                                attempt.countDown();
                                open(runtime, "space-b", "second");
                            });
            if (!attempt.await(2, TimeUnit.SECONDS))
                throw new AssertionError("acquire not started");
            try {
                unrelated.get(2, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
            retirement.get(2, TimeUnit.SECONDS);
            unrelated.get(2, TimeUnit.SECONDS);
        }
    }

    @Test
    void shutdownClosesRemainingProvidersAfterOneFails() {
        var closed = new AtomicInteger();
        var runtime =
                runtime(
                        provider(
                                () -> {
                                    throw new IllegalStateException("fixture");
                                }),
                        provider(closed::incrementAndGet));
        open(runtime, "space-a", "first");
        open(runtime, "space-b", "second");
        assertDoesNotThrow(runtime::close);
        assertEquals(1, closed.get());
    }
}

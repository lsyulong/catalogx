package io.catalogx.server.runtime;

import io.catalogx.core.DomainException;
import io.catalogx.core.connections.ConnectionRepository.Connection;
import io.catalogx.core.connections.ConnectionRepository.Stored;
import io.catalogx.core.connections.ConnectionService;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.*;

import org.noear.solon.annotation.Destroy;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/**
 * Versioned, reference-counted instances; rotations retire clients after in-flight calls finish.
 */
public final class ConnectionRuntime implements AutoCloseable {
    private final ConnectionService service;
    private final ProviderRegistry registry;
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Set<Entry> live = new HashSet<>();
    private boolean closed;

    public ConnectionRuntime(ConnectionService service, ProviderRegistry registry) {
        this.service = service;
        this.registry = registry;
    }

    public Lease acquire(Actor actor, String workspace, String id) {
        var stored = service.stored(actor, workspace, id);
        var connection = stored.connection();
        if (!connection.enabled()) throw new DomainException(409, "CONNECTION_DISABLED", "连接已停用");
        String key = workspace + ":" + id;
        var reservation = reserve(key, connection.version());
        var entry = reservation.entry();
        try {
            if (reservation.open()) open(entry, stored, actor);
            var provider = await(entry);
            synchronized (this) {
                if (entry.retired) throw DomainException.conflict();
            }
            return new Lease(entry, provider, connection);
        } catch (RuntimeException | Error error) {
            release(entry);
            throw error;
        }
    }

    private Reservation reserve(String key, long version) {
        for (; ; ) {
            Entry closing;
            synchronized (this) {
                if (closed) throw new DomainException(503, "CONNECTION_RUNTIME_CLOSED", "连接服务已关闭");
                var current = entries.get(key);
                if (current != null) {
                    if (current.version > version) throw DomainException.conflict();
                    if (current.version == version) {
                        current.references++;
                        return new Reservation(current, false);
                    }
                    closing = retire(current);
                } else {
                    closing = null;
                }
                if (closing == null && live.size() < 32) {
                    var entry = new Entry(key, version);
                    entry.references = 1;
                    entries.put(key, entry);
                    live.add(entry);
                    return new Reservation(entry, true);
                }
                if (closing == null) {
                    var idle =
                            entries.values().stream()
                                    .filter(e -> e.references == 0)
                                    .findFirst()
                                    .orElseThrow(
                                            () ->
                                                    new DomainException(
                                                            429,
                                                            "CONNECTION_CAPACITY",
                                                            "连接使用中，请稍后重试"));
                    closing = retire(idle);
                }
            }
            closeEntry(closing);
        }
    }

    private void open(Entry entry, Stored stored, Actor actor) {
        var connection = stored.connection();
        Provider created = null;
        try {
            var factory =
                    registry.factory(connection.provider())
                            .orElseThrow(
                                    () ->
                                            new DomainException(
                                                    503, "PLUGIN_UNAVAILABLE", "连接插件未加载"));
            created =
                    Objects.requireNonNull(
                            factory.open(
                                    new ProviderFactory.Settings(
                                            connection.id(),
                                            connection.endpoint(),
                                            connection.auxiliaryEndpoint(),
                                            service.credential(stored))));
            var latest =
                    service.stored(actor, connection.workspaceId(), connection.id()).connection();
            if (!latest.enabled() || latest.version() != connection.version())
                throw DomainException.conflict();
            entry.ready.complete(created);
        } catch (RuntimeException | Error error) {
            synchronized (this) {
                retire(entry);
            }
            entry.ready.completeExceptionally(error);
            if (created != null) closeProvider(created);
            throw error;
        }
    }

    private static Provider await(Entry entry) {
        try {
            return entry.ready.join();
        } catch (CompletionException failure) {
            if (failure.getCause() instanceof RuntimeException error) throw error;
            if (failure.getCause() instanceof Error error) throw error;
            throw failure;
        }
    }

    public void invalidate(String workspace, String id) {
        Entry closing;
        synchronized (this) {
            var entry = entries.get(workspace + ":" + id);
            closing = entry == null ? null : retire(entry);
        }
        if (closing != null) closeEntry(closing);
    }

    private Entry retire(Entry entry) {
        entries.remove(entry.key, entry);
        entry.retired = true;
        return entry.references == 0 ? entry : null;
    }

    private void release(Entry entry) {
        boolean free;
        synchronized (this) {
            free = --entry.references == 0 && entry.retired;
        }
        if (free) closeEntry(entry);
    }

    private void closeEntry(Entry entry) {
        try {
            if (!entry.ready.isCompletedExceptionally()) closeProvider(entry.ready.join());
        } finally {
            synchronized (this) {
                live.remove(entry);
            }
        }
    }

    private static void closeProvider(Provider provider) {
        try {
            provider.close();
        } catch (RuntimeException error) {
            System.getLogger(ConnectionRuntime.class.getName())
                    .log(System.Logger.Level.WARNING, "Connection provider cleanup failed");
        }
    }

    public Probe probe(Actor actor, String workspace, String id) {
        try (var lease = acquire(actor, workspace, id)) {
            var provider = lease.provider();
            if (provider instanceof QueryProvider query) {
                String scope = "probe-" + UUID.randomUUID();
                try {
                    var result =
                            query.executeScoped(
                                    scope,
                                    "SELECT 1 AS catalogx_probe",
                                    1,
                                    Duration.ofSeconds(5),
                                    new QueryCancellation());
                    boolean ready = result.columns().size() == 1 && result.rows().size() == 1;
                    return new Probe(
                            ready ? "AVAILABLE" : "UNREACHABLE",
                            ready ? "SQL 协议验证成功" : "查询服务未返回预期结果",
                            Instant.now(),
                            ready);
                } catch (ProviderException error) {
                    return new Probe("UNREACHABLE", "SQL 协议验证失败", Instant.now(), false);
                } finally {
                    query.closeScope(scope);
                }
            }
            var health = provider.probe();
            // Catalog enumeration exercises the metadata protocol, rather than an HTTP liveness
            // path.
            if (provider instanceof MetadataProvider metadata
                    && health.state() == ProviderHealth.State.AVAILABLE
                    && metadata.manifest().operations().stream()
                            .anyMatch(o -> o.id().equals("listMetalakes") && o.available())) {
                try {
                    metadata.invoke(
                            new MetadataProvider.Request(
                                    "listMetalakes", Map.of(), Map.of(), null));
                } catch (RuntimeException error) {
                    return new Probe("UNREACHABLE", "目录协议验证失败，请检查凭据和权限", Instant.now(), false);
                }
            }
            return new Probe(health.state().name(), health.message(), health.checkedAt(), false);
        }
    }

    public record Probe(String state, String message, Instant checkedAt, boolean sqlReady) {}

    private record Reservation(Entry entry, boolean open) {}

    private static final class Entry {
        final String key;
        final long version;
        final CompletableFuture<Provider> ready = new CompletableFuture<>();
        int references;
        boolean retired;

        Entry(String key, long version) {
            this.key = key;
            this.version = version;
        }
    }

    public final class Lease implements AutoCloseable {
        private Entry entry;
        private final Provider provider;
        private final Connection connection;

        private Lease(Entry entry, Provider provider, Connection connection) {
            this.entry = entry;
            this.provider = provider;
            this.connection = connection;
        }

        public synchronized Provider provider() {
            if (entry == null) throw new IllegalStateException("Connection lease closed");
            return provider;
        }

        public Connection connection() {
            return connection;
        }

        @Override
        public void close() {
            Entry released;
            synchronized (this) {
                released = entry;
                entry = null;
            }
            if (released != null) release(released);
        }
    }

    @Destroy
    @Override
    public void close() {
        var closing = new ArrayList<Entry>();
        synchronized (this) {
            if (closed) return;
            closed = true;
            for (var entry : List.copyOf(entries.values())) {
                var detached = retire(entry);
                if (detached != null) closing.add(detached);
            }
        }
        closing.forEach(this::closeEntry);
    }
}

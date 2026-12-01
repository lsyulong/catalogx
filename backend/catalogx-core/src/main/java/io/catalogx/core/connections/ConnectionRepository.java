package io.catalogx.core.connections;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;

import java.util.Optional;

public interface ConnectionRepository {
    record Connection(
            String id,
            String workspaceId,
            String name,
            String provider,
            String endpoint,
            String auxiliaryEndpoint,
            String scopeMetalake,
            String scopeCatalog,
            boolean enabled,
            boolean credentialConfigured,
            long credentialRevision,
            long version) {}

    record Stored(Connection connection, String encryptedCredential) {
        @Override
        public String toString() {
            return "StoredConnection[id=" + connection.id() + ", credentials=REDACTED]";
        }
    }

    PageSlice<Connection> list(String workspace, int page, int size);

    Optional<Stored> find(String workspace, String id);

    Connection save(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String name,
            String provider,
            String endpoint,
            String auxiliary,
            String scopeMetalake,
            String scopeCatalog,
            boolean enabled,
            String encryptedCredential,
            boolean replace,
            long credentialRevision);

    void delete(String workspace, Actor actor, String id, long version);
}

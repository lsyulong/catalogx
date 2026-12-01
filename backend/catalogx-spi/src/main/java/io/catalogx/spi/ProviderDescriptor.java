package io.catalogx.spi;

import java.util.Set;

public record ProviderDescriptor(
        String id, String name, Kind kind, Set<Capability> capabilities, boolean configured) {
    public ProviderDescriptor {
        capabilities = Set.copyOf(capabilities);
    }

    public enum Kind {
        CATALOG,
        QUERY_ENGINE
    }

    public enum Capability {
        SERVICE_HEALTH,
        CATALOG_DISCOVERY,
        CATALOG_INVENTORY,
        SQL_QUERY,
        SQL_STREAMING,
        METADATA_ADMIN
    }
}

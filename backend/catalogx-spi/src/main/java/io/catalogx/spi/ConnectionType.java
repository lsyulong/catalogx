package io.catalogx.spi;

/** Configuration fields and supported endpoint protocol for a connection factory. */
public record ConnectionType(
        String id,
        String name,
        ProviderDescriptor.Kind kind,
        Protocol protocol,
        boolean auxiliaryEndpoint,
        boolean catalogScope,
        java.util.Set<ProviderDescriptor.Capability> capabilities) {
    public ConnectionType {
        if (id == null || !id.matches("[a-z][a-z0-9-]{1,31}") || name == null || name.isBlank())
            throw new IllegalArgumentException("Invalid connection type");
        java.util.Objects.requireNonNull(kind);
        java.util.Objects.requireNonNull(protocol);
        capabilities = java.util.Set.copyOf(capabilities);
    }

    public enum Protocol {
        HTTP,
        FLIGHT
    }
}

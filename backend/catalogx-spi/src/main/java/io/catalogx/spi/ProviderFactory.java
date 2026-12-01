package io.catalogx.spi;

/** A Solon plugin registers one factory; hosts own connection-instance lifecycle. */
public interface ProviderFactory {
    String type();

    default java.util.Optional<ConnectionType> connectionType() {
        return java.util.Optional.empty();
    }

    Provider open(Settings settings);

    record Settings(String id, String endpoint, String auxiliaryEndpoint, String authorization) {
        @Override
        public String toString() {
            return "ProviderSettings[id=" + id + ", credentials=REDACTED]";
        }
    }
}

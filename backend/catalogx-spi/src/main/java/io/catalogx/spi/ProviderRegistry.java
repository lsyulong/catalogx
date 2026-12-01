package io.catalogx.spi;

import java.util.List;
import java.util.Optional;

public interface ProviderRegistry {
    default void registerFactory(ProviderFactory factory) {
        throw new UnsupportedOperationException("Connection factories unavailable");
    }

    default Optional<ProviderFactory> factory(String type) {
        return Optional.empty();
    }

    default Optional<ConnectionType> connectionType(String type) {
        return factory(type).flatMap(ProviderFactory::connectionType);
    }

    default List<ConnectionType> connectionTypes() {
        return List.of();
    }

    void register(Provider provider);

    Optional<Provider> find(String id);

    List<ProviderDescriptor> descriptors();
}

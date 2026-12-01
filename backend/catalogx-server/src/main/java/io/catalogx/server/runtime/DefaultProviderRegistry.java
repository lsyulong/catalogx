package io.catalogx.server.runtime;

import io.catalogx.spi.ConnectionType;
import io.catalogx.spi.Provider;
import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderFactory;
import io.catalogx.spi.ProviderRegistry;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class DefaultProviderRegistry implements ProviderRegistry {
    private final java.util.concurrent.ConcurrentMap<String, ProviderFactory> factories =
            new ConcurrentHashMap<>();

    @Override
    public void registerFactory(ProviderFactory factory) {
        factory.connectionType()
                .ifPresent(
                        type -> {
                            if (!type.id().equals(factory.type()))
                                throw new IllegalArgumentException(
                                        "Connection type must match provider factory");
                        });
        if (factories.putIfAbsent(factory.type(), factory) != null)
            throw new IllegalStateException("Duplicate provider factory");
    }

    @Override
    public Optional<ProviderFactory> factory(String type) {
        return Optional.ofNullable(factories.get(type));
    }

    @Override
    public List<ConnectionType> connectionTypes() {
        return factories.values().stream()
                .map(ProviderFactory::connectionType)
                .flatMap(Optional::stream)
                .sorted(Comparator.comparing(ConnectionType::id))
                .toList();
    }

    private final ConcurrentHashMap<String, Provider> providers = new ConcurrentHashMap<>();

    @Override
    public void register(Provider provider) {
        String id = provider.descriptor().id();
        if (id == null || !id.matches("[a-z][a-z0-9-]{1,47}"))
            throw new IllegalArgumentException("Invalid provider ID");
        if (providers.putIfAbsent(id, provider) != null)
            throw new IllegalStateException("Duplicate provider ID: " + id);
    }

    @Override
    public Optional<Provider> find(String id) {
        return Optional.ofNullable(providers.get(id));
    }

    @Override
    public List<ProviderDescriptor> descriptors() {
        return providers.values().stream()
                .map(Provider::descriptor)
                .sorted(Comparator.comparing(ProviderDescriptor::id))
                .toList();
    }
}

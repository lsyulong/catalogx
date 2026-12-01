package io.catalogx.plugins.swanlake.integration;

import io.catalogx.plugins.swanlake.SwanLakeProvider;
import io.catalogx.spi.ConnectionType;
import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderDescriptor.Capability;
import io.catalogx.spi.ProviderRegistry;

import org.noear.solon.core.AppContext;
import org.noear.solon.core.Plugin;

public final class SwanLakeSolonPlugin implements Plugin {
    private SwanLakeProvider provider;

    @Override
    public void start(AppContext context) {
        provider =
                new SwanLakeProvider(
                        context.cfg().get("catalogx.providers.swanlake.statusUrl", ""),
                        context.cfg().get("catalogx.providers.swanlake.flightUrl", ""));
        context.getBeanAsync(
                ProviderRegistry.class,
                registry -> {
                    registry.register(provider);
                    registry.registerFactory(
                            new io.catalogx.spi.ProviderFactory() {
                                public String type() {
                                    return "swanlake";
                                }

                                @Override
                                public java.util.Optional<ConnectionType> connectionType() {
                                    return java.util.Optional.of(
                                            new ConnectionType(
                                                    type(),
                                                    "SwanLake",
                                                    ProviderDescriptor.Kind.QUERY_ENGINE,
                                                    ConnectionType.Protocol.FLIGHT,
                                                    true,
                                                    false,
                                                    java.util.Set.of(
                                                            Capability.SERVICE_HEALTH,
                                                            Capability.SQL_QUERY,
                                                            Capability.SQL_STREAMING)));
                                }

                                public io.catalogx.spi.Provider open(Settings settings) {
                                    return new SwanLakeProvider(
                                            settings.auxiliaryEndpoint(),
                                            settings.endpoint(),
                                            settings.authorization());
                                }
                            });
                });
    }

    @Override
    public void stop() {
        if (provider != null) provider.close();
    }
}

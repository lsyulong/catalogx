package io.catalogx.plugins.gravitino.integration;

import io.catalogx.plugins.gravitino.GravitinoProvider;
import io.catalogx.spi.ConnectionType;
import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderRegistry;

import org.noear.solon.core.AppContext;
import org.noear.solon.core.Plugin;

public final class GravitinoSolonPlugin implements Plugin {
    private GravitinoProvider provider;

    @Override
    public void start(AppContext context) {
        provider =
                new GravitinoProvider(
                        context.cfg().get("catalogx.providers.gravitino.url", ""),
                        context.cfg().get("catalogx.providers.gravitino.authorization", ""));
        context.getBeanAsync(
                ProviderRegistry.class,
                registry -> {
                    registry.register(provider);
                    registry.registerFactory(
                            new io.catalogx.spi.ProviderFactory() {
                                public String type() {
                                    return "gravitino";
                                }

                                @Override
                                public java.util.Optional<ConnectionType> connectionType() {
                                    return java.util.Optional.of(
                                            new ConnectionType(
                                                    type(),
                                                    "Gravitino",
                                                    ProviderDescriptor.Kind.CATALOG,
                                                    ConnectionType.Protocol.HTTP,
                                                    false,
                                                    true,
                                                    provider.descriptor().capabilities()));
                                }

                                public io.catalogx.spi.Provider open(Settings settings) {
                                    return new GravitinoProvider(
                                            settings.endpoint(), settings.authorization());
                                }
                            });
                });
    }

    @Override
    public void stop() {
        if (provider != null) provider.close();
    }
}

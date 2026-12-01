package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.spi.Provider;
import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderHealth;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Set;

class DefaultProviderRegistryTest {
    @Test
    void duplicateIdsFailInsteadOfReplacingAnActiveProvider() {
        var registry = new DefaultProviderRegistry();
        Provider first = provider("catalog");
        registry.register(first);
        assertThrows(IllegalStateException.class, () -> registry.register(provider("catalog")));
        assertSame(first, registry.find("catalog").orElseThrow());
    }

    @Test
    void providerDescriptorsAreStableAndImmutable() {
        var registry = new DefaultProviderRegistry();
        registry.register(provider("zeta"));
        registry.register(provider("alpha"));
        assertEquals("alpha", registry.descriptors().getFirst().id());
        assertThrows(UnsupportedOperationException.class, () -> registry.descriptors().clear());
    }

    private static Provider provider(String id) {
        return new Provider() {
            @Override
            public ProviderDescriptor descriptor() {
                return new ProviderDescriptor(
                        id, id, ProviderDescriptor.Kind.CATALOG, Set.of(), false);
            }

            @Override
            public ProviderHealth probe() {
                return new ProviderHealth(ProviderHealth.State.DISABLED, "fixture", Instant.now());
            }
        };
    }
}

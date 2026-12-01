package io.catalogx.server.runtime.plans;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.DomainException;
import io.catalogx.spi.MetadataProvider;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.function.Function;

final class IcebergCatalogPlanTest {
    private final IcebergCatalogPlan plan =
            new IcebergCatalogPlan("http://gravitino:9001/iceberg", "lake", "sales");
    private final CatalogPlanDialect.Source source =
            new CatalogPlanDialect.Source("lake", "sales", Map.of(), "lake_sales", "");

    @Test
    void discoversWithinThePinAndBuildsAReadOnlyPlan() {
        var discovery =
                metadata(
                        request -> {
                            assertEquals("getIcebergRestServiceUri", request.operationId());
                            assertEquals(Map.of("metalake", "lake"), request.query());
                            return Map.of("uri", "http://gravitino:9001/iceberg/");
                        });
        var sql = plan.readOnlyPlan(discovery, source);
        assertEquals(
                "ATTACH 'sales' AS \"lake_sales\" (TYPE ICEBERG, ENDPOINT "
                        + "'http://gravitino:9001/iceberg', AUTHORIZATION_TYPE 'none', "
                        + "ACCESS_DELEGATION_MODE 'none', READ_ONLY)",
                sql);
        assertDoesNotThrow(() -> plan.validateStoredPlan(source, sql));
    }

    @Test
    void delegationChangeInvalidatesThePreviousReadOnlyPlan() {
        var discovery = metadata(request -> Map.of("uri", "http://gravitino:9001/iceberg"));
        var vended =
                new IcebergCatalogPlan(
                        "http://gravitino:9001/iceberg", "lake", "sales", "vended_credentials");
        var sql = vended.readOnlyPlan(discovery, source);
        assertTrue(sql.endsWith("ACCESS_DELEGATION_MODE 'vended_credentials', READ_ONLY)"));
        assertThrows(
                DomainException.class,
                () -> vended.validateStoredPlan(source, plan.readOnlyPlan(discovery, source)));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new IcebergCatalogPlan(
                                "http://gravitino:9001/iceberg", "lake", "sales", "unknown"));
    }

    @Test
    void neverTrustsAnUnmatchedAdvertisedEndpointOrUnpinnedCatalog() {
        for (String uri :
                new String[] {
                    "http://another-host:9001/iceberg",
                    "http://gravitino:9001/iceberg?forward=other",
                    "http://gravitino:9001/elsewhere"
                }) {
            var provider = metadata(request -> Map.of("uri", uri));
            assertThrows(DomainException.class, () -> plan.readOnlyPlan(provider, source));
        }
        var noDiscovery = metadata(request -> fail("Unpinned catalogs must fail before discovery"));
        var other = new CatalogPlanDialect.Source("lake", "other", Map.of(), "lake_other", "");
        assertThrows(DomainException.class, () -> plan.readOnlyPlan(noDiscovery, other));
    }

    @Test
    void rejectsStoredPlansAfterTheTrustedEndpointChanges() {
        var discovery = metadata(request -> Map.of("uri", "http://gravitino:9001/iceberg"));
        var sql = plan.readOnlyPlan(discovery, source);
        var changed = new IcebergCatalogPlan("http://gravitino:9002/iceberg", "lake", "sales");
        assertThrows(DomainException.class, () -> changed.validateStoredPlan(source, sql));
    }

    private static MetadataProvider metadata(
            Function<MetadataProvider.Request, Map<String, Object>> reply) {
        return (MetadataProvider)
                Proxy.newProxyInstance(
                        MetadataProvider.class.getClassLoader(),
                        new Class<?>[] {MetadataProvider.class},
                        (ignored, method, args) -> {
                            if (!method.getName().equals("invoke"))
                                throw new UnsupportedOperationException(method.getName());
                            return new MetadataProvider.Reply(
                                    200, reply.apply((MetadataProvider.Request) args[0]));
                        });
    }
}

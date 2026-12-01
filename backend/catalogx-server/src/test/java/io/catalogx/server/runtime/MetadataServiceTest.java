package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.analysis.AnalysisRepository;
import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.workspace.Workspace;
import io.catalogx.spi.*;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;

class MetadataServiceTest {
    private final Actor admin = new Actor("admin", "Admin", true);
    private final List<String> transitions = new ArrayList<>();
    private boolean owner = true;
    private int requests;
    private boolean uncertain;
    private final CatalogRepository catalog =
            (CatalogRepository)
                    Proxy.newProxyInstance(
                            CatalogRepository.class.getClassLoader(),
                            new Class<?>[] {CatalogRepository.class},
                            (proxy, method, args) -> {
                                if (method.getName().equals("role"))
                                    return owner
                                            ? Optional.of(Workspace.Role.OWNER)
                                            : Optional.empty();
                                if (method.getName().equals("importTypedExternal"))
                                    return new Asset(
                                            "asset",
                                            (String) args[0],
                                            (String) args[1],
                                            (String) args[2],
                                            (String) args[3],
                                            (String) args[4],
                                            (String) args[5],
                                            0,
                                            java.time.OffsetDateTime.now(),
                                            java.time.OffsetDateTime.now());
                                throw new UnsupportedOperationException(method.getName());
                            });

    private MetadataProvider provider(boolean fail) {
        return new MetadataProvider() {
            public ProviderDescriptor descriptor() {
                return new ProviderDescriptor(
                        "gravitino",
                        "Gravitino",
                        ProviderDescriptor.Kind.CATALOG,
                        Set.of(ProviderDescriptor.Capability.METADATA_ADMIN),
                        true);
            }

            public ProviderHealth probe() {
                return new ProviderHealth(ProviderHealth.State.AVAILABLE, "test", Instant.now());
            }

            public List<CatalogReference> listCatalogs(String metalake) {
                return List.of();
            }

            public List<String> listSchemas(String lake, String catalog) {
                return List.of();
            }

            public List<String> listTables(String lake, String catalog, String schema) {
                return List.of();
            }

            public TableReference loadTable(
                    String lake, String catalog, String schema, String table) {
                return new TableReference(table, "");
            }

            public Manifest manifest() {
                return new Manifest(
                        "test",
                        "test",
                        "test",
                        List.of(
                                new Operation(
                                        "write",
                                        "catalogs",
                                        "POST",
                                        "/catalogs",
                                        "",
                                        List.of(),
                                        Map.of(),
                                        true,
                                        false,
                                        true,
                                        ""),
                                new Operation(
                                        "read",
                                        "catalogs",
                                        "GET",
                                        "/catalogs",
                                        "",
                                        List.of(),
                                        Map.of(),
                                        false,
                                        true,
                                        true,
                                        "")));
            }

            public Reply invoke(Request input) {
                requests++;
                if (fail) throw new ProviderCallException(503, uncertain, "safe failure");
                return new Reply(
                        200,
                        Map.of(
                                "model",
                                Map.of(
                                        "name",
                                        input.path().get("model"),
                                        "comment",
                                        "Description")));
            }
        };
    }

    private DefaultProviderRegistry registry(boolean fail) {
        var registry = new DefaultProviderRegistry();
        registry.register(provider(fail));
        return registry;
    }

    private AnalysisRepository history() {
        return (AnalysisRepository)
                Proxy.newProxyInstance(
                        AnalysisRepository.class.getClassLoader(),
                        new Class<?>[] {AnalysisRepository.class},
                        (proxy, method, args) -> {
                            if (method.getName().equals("beginOperation")) {
                                transitions.add("PENDING");
                                return new AnalysisRepository.Operation(
                                        "journal",
                                        "space",
                                        admin.id(),
                                        (String) args[2],
                                        "PENDING",
                                        Instant.now(),
                                        null,
                                        "");
                            }
                            if (method.getName().equals("finishOperation")) {
                                transitions.add((String) args[3]);
                                return null;
                            }
                            throw new UnsupportedOperationException(method.getName());
                        });
    }

    @Test
    void failedMutationsAreJournaledAsUnknownOnlyWhenTheUpstreamMayHaveCommitted() {
        var service = new MetadataService(registry(true), new AccessService(catalog), history());
        var request =
                new MetadataProvider.Request(
                        "write", Map.of(), Map.of(), Map.of("password", "not-persisted"));
        assertEquals(
                "UPSTREAM_REJECTED",
                assertThrows(DomainException.class, () -> service.execute(admin, "space", request))
                        .code());
        assertEquals(List.of("PENDING", "FAILED"), transitions);
        transitions.clear();
        uncertain = true;
        assertEquals(
                "UPSTREAM_RESULT_UNKNOWN",
                assertThrows(DomainException.class, () -> service.execute(admin, "space", request))
                        .code());
        assertEquals(List.of("PENDING", "UNKNOWN"), transitions);
        transitions.clear();
        assertThrows(
                DomainException.class,
                () ->
                        service.execute(
                                admin,
                                "space",
                                new MetadataProvider.Request("read", Map.of(), Map.of(), null)));
        assertTrue(transitions.isEmpty(), "Read failures must not create mutation journals");
    }

    @Test
    void multiTypeRegistrationUsesVerifiedMetadataAndCannotRunAfterMembershipRevocation() {
        var service =
                new CatalogImportService(registry(false), new AccessService(catalog), catalog);
        var model =
                service.registerObject(
                        admin, "space", "lake", "models", "schema", "name with space", "MODEL");
        assertEquals("MODEL", model.kind());
        assertEquals("gravitino+model://lake/models/schema/name%20with%20space", model.source());
        assertEquals("Description", model.description());
        owner = false;
        assertEquals(
                403,
                assertThrows(
                                DomainException.class,
                                () ->
                                        service.registerObject(
                                                admin, "space", "lake", "models", "schema", "name",
                                                "MODEL"))
                        .status());
        assertEquals(1, requests);
        assertEquals(
                400,
                assertThrows(
                                DomainException.class,
                                () ->
                                        service.objects(
                                                admin, "lake", "models", "schema", "EXECUTABLE"))
                        .status());
    }
}

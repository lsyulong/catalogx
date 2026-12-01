package io.catalogx.server;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.infrastructure.persistence.DatabaseConfiguration;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.exception.FlywayValidateException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.noear.solon.Solon;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import javax.sql.DataSource;

class PlatformIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static final String PASSWORD = UUID.randomUUID() + "Aa1!";
    private static EmbeddedPostgres postgres;
    private static DataSource database;
    private static String base;
    private static String admin;
    private static String editor;
    private static String reader;
    private static String editorId;
    private static String readerId;
    private static DatabaseConfiguration lifecycle;
    private String workspace;

    @BeforeAll
    static void start() throws Exception {
        postgres = EmbeddedPostgres.builder().setPort(0).start();
        database = postgres.getPostgresDatabase();
        String jdbc;
        try (Connection connection = database.getConnection()) {
            jdbc = connection.getMetaData().getURL();
        }
        int port;
        try (ServerSocket socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        base = "http://127.0.0.1:" + port;
        CatalogxApplication.start(
                new String[] {
                    "--server.port=" + port,
                    "--catalogx.sync.schedulerEnabled=false",
                    "--catalogx.maintenance.enabled=false",
                    "--catalogx.security.sharedLoginThrottle=false",
                    "--catalogx.results.directory="
                            + Files.createTempDirectory("catalogx-result-tests-"),
                    "--catalogx.secrets.masterKey="
                            + java.util.Base64.getEncoder().encodeToString(new byte[32]),
                    "--catalogx.database.url=" + jdbc,
                    "--catalogx.database.username=postgres",
                    "--catalogx.database.password=postgres",
                    "--catalogx.bootstrap.username=admin",
                    "--catalogx.bootstrap.password=" + PASSWORD
                });
        lifecycle = Solon.context().getBean(DatabaseConfiguration.class);
        admin = login("admin");
        editorId =
                json(
                                send(
                                        "POST",
                                        "/api/v1/users",
                                        admin,
                                        null,
                                        Map.of(
                                                "username",
                                                "editor",
                                                "displayName",
                                                "编辑者",
                                                "password",
                                                PASSWORD)),
                                201)
                        .path("id")
                        .asText();
        readerId =
                json(
                                send(
                                        "POST",
                                        "/api/v1/users",
                                        admin,
                                        null,
                                        Map.of(
                                                "username",
                                                "reader",
                                                "displayName",
                                                "只读成员",
                                                "password",
                                                PASSWORD)),
                                201)
                        .path("id")
                        .asText();
        editor = login("editor");
        reader = login("reader");
    }

    @AfterAll
    static void stop() throws Exception {
        try {
            if (Solon.app() != null) Solon.stopBlock(false, 0);
            if (lifecycle != null) assertTrue(lifecycle.closed(), "Solon must close HikariCP");
        } finally {
            HTTP.close();
            if (postgres != null) postgres.close();
        }
    }

    @BeforeEach
    void isolate() throws Exception {
        workspace =
                json(
                                send(
                                        "POST",
                                        "/api/v1/workspaces",
                                        admin,
                                        null,
                                        Map.of(
                                                "slug",
                                                "test-" + UUID.randomUUID(),
                                                "name",
                                                "隔离工作空间")),
                                201)
                        .path("id")
                        .asText();
        assertEquals(
                200,
                send(
                                "PUT",
                                "/api/v1/members/" + editorId,
                                admin,
                                workspace,
                                Map.of("role", "EDITOR"))
                        .statusCode());
        assertEquals(
                200,
                send(
                                "PUT",
                                "/api/v1/members/" + readerId,
                                admin,
                                workspace,
                                Map.of("role", "VIEWER"))
                        .statusCode());
    }

    @Test
    void registrationRollsBackWhenWritingMetadataFails() throws Exception {
        var upstream =
                com.sun.net.httpserver.HttpServer.create(
                        new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        upstream.createContext(
                "/api/metalakes/lake/catalogs/catalog/schemas/sales/tables/review_table",
                exchange -> {
                    byte[] bytes =
                            JSON.writeValueAsBytes(
                                    Map.of("code", 0, "table", Map.of("name", "review_table")));
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(bytes);
                    }
                });
        upstream.start();
        try (var sql = database.getConnection();
                var statement = sql.createStatement()) {
            var actor = currentAdmin();
            var connections =
                    Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
            var source =
                    connections.save(
                            actor,
                            workspace,
                            null,
                            null,
                            "review-source",
                            "gravitino",
                            "http://127.0.0.1:" + upstream.getAddress().getPort(),
                            "",
                            "lake",
                            "catalog",
                            true,
                            null,
                            false);
            statement.execute(
                    "CREATE FUNCTION review_fail_observation() RETURNS trigger LANGUAGE plpgsql AS"
                            + " $$ BEGIN RAISE EXCEPTION 'isolated observation failure'; END; $$");
            statement.execute(
                    "CREATE TRIGGER review_fail_observation BEFORE INSERT OR UPDATE ON"
                            + " cx_asset_profile FOR EACH ROW EXECUTE FUNCTION"
                            + " review_fail_observation()");
            try {
                var response =
                        send(
                                "POST",
                                "/api/v1/connections/" + source.id() + "/register",
                                admin,
                                workspace,
                                Map.of("schema", "sales", "name", "review_table", "kind", "TABLE"));
                var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
                var exists =
                        catalog.assetByQualifiedName(workspace, "lake.catalog.sales.review_table")
                                .isPresent();
                assertTrue(response.statusCode() >= 400);
                assertFalse(exists, "a failed registration must not leave an asset");
            } finally {
                statement.execute("DROP TRIGGER review_fail_observation ON cx_asset_profile");
                statement.execute("DROP FUNCTION review_fail_observation()");
            }
        } finally {
            upstream.stop(0);
        }
    }

    @Test
    void aRegisteredThirdFactoryCanBeSavedProbedAndListed() throws Exception {
        var registry = Solon.context().getBean(io.catalogx.spi.ProviderRegistry.class);
        registry.registerFactory(
                new io.catalogx.spi.ProviderFactory() {
                    @Override
                    public String type() {
                        return "fixture-catalog";
                    }

                    @Override
                    public java.util.Optional<io.catalogx.spi.ConnectionType> connectionType() {
                        return java.util.Optional.of(
                                new io.catalogx.spi.ConnectionType(
                                        type(),
                                        "Test catalog factory",
                                        io.catalogx.spi.ProviderDescriptor.Kind.CATALOG,
                                        io.catalogx.spi.ConnectionType.Protocol.HTTP,
                                        false,
                                        true,
                                        java.util.Set.of(
                                                io.catalogx.spi.ProviderDescriptor.Capability
                                                        .SERVICE_HEALTH)));
                    }

                    @Override
                    public io.catalogx.spi.Provider open(Settings settings) {
                        return new io.catalogx.spi.Provider() {
                            @Override
                            public io.catalogx.spi.ProviderDescriptor descriptor() {
                                var type = connectionType().orElseThrow();
                                return new io.catalogx.spi.ProviderDescriptor(
                                        type.id(),
                                        type.name(),
                                        type.kind(),
                                        type.capabilities(),
                                        true);
                            }

                            @Override
                            public io.catalogx.spi.ProviderHealth probe() {
                                return new io.catalogx.spi.ProviderHealth(
                                        io.catalogx.spi.ProviderHealth.State.AVAILABLE,
                                        "fixture",
                                        java.time.Instant.now());
                            }
                        };
                    }
                });
        assertEquals(
                403,
                send("GET", "/api/v1/connections/types", editor, workspace, null).statusCode());
        var types = json(send("GET", "/api/v1/connections/types", admin, workspace, null), 200);
        assertTrue(types.toString().contains("fixture-catalog"));
        var input =
                Map.of(
                        "provider",
                        "fixture-catalog",
                        "name",
                        "Test catalog connection",
                        "endpoint",
                        "http://127.0.0.1:8090",
                        "enabled",
                        true);
        var saved = json(send("POST", "/api/v1/connections", admin, workspace, input), 201);
        assertEquals("fixture-catalog", saved.path("provider").asText());
        var probe =
                json(
                        send(
                                "POST",
                                "/api/v1/connections/" + saved.path("id").asText() + "/probe",
                                admin,
                                workspace,
                                null),
                        200);
        assertEquals("AVAILABLE", probe.path("state").asText());
        var unknown = new java.util.HashMap<String, Object>(input);
        unknown.put("provider", "not-installed");
        assertEquals(
                400, send("POST", "/api/v1/connections", admin, workspace, unknown).statusCode());
    }

    @Test
    void unauthenticatedRequestsAndInvalidPasswordsAreRejected() throws Exception {
        assertEquals(401, send("GET", "/api/v1/assets", null, workspace, null).statusCode());
        var failure =
                send(
                        "POST",
                        "/api/v1/auth/login",
                        null,
                        null,
                        Map.of("username", "admin", "password", "incorrect"));
        assertEquals(401, failure.statusCode());
        assertFalse(failure.body().contains("passwordHash"));
        assertEquals(200, send("GET", "/health/ready", null, null, null).statusCode());
    }

    @Test
    void mapperCrudXmlUpdatesAndLogicalDeletionWork() throws Exception {
        JsonNode created = create(editor, workspace, "Orders", "lake.sales.orders");
        String id = created.path("id").asText();
        assertEquals(0, created.path("version").asLong());
        JsonNode updated =
                json(
                        send(
                                "PUT",
                                "/api/v1/assets/" + id,
                                editor,
                                workspace,
                                Map.of("name", "订单", "description", "正式业务资产", "version", 0)),
                        200);
        assertEquals(1, updated.path("version").asLong());
        assertEquals(
                200,
                send("DELETE", "/api/v1/assets/" + id + "?version=1", editor, workspace, null)
                        .statusCode());
        assertEquals(0, list(editor, workspace).path("total").asInt());
        try (var connection = database.getConnection();
                var statement =
                        connection.prepareStatement("SELECT deleted FROM cx_asset WHERE id = ?")) {
            statement.setString(1, id);
            try (var result = statement.executeQuery()) {
                assertTrue(result.next());
                assertTrue(result.getBoolean(1));
            }
        }
        var events = json(send("GET", "/api/v1/audit", admin, workspace, null), 200).path("items");
        assertTrue(events.toString().contains("ASSET_CREATED"));
        assertTrue(events.toString().contains("ASSET_UPDATED"));
        assertTrue(events.toString().contains("ASSET_DELETED"));
    }

    @Test
    void readonlyMembersCannotWriteOrReadAudit() throws Exception {
        assertEquals(
                403,
                send("POST", "/api/v1/assets", reader, workspace, assetBody("Blocked", "blocked"))
                        .statusCode());
        assertEquals(0, list(reader, workspace).path("total").asInt());
        assertEquals(403, send("GET", "/api/v1/audit", reader, workspace, null).statusCode());
        assertEquals(
                403,
                send(
                                "POST",
                                "/api/v1/workspaces",
                                reader,
                                null,
                                Map.of("slug", "blocked", "name", "Blocked"))
                        .statusCode());
    }

    @Test
    void workspaceAndObjectBoundariesAreBothEnforced() throws Exception {
        String other =
                json(
                                send(
                                        "POST",
                                        "/api/v1/workspaces",
                                        admin,
                                        null,
                                        Map.of(
                                                "slug",
                                                "other-" + UUID.randomUUID(),
                                                "name",
                                                "另一个空间")),
                                201)
                        .path("id")
                        .asText();
        String foreignId = create(admin, other, "Foreign", "foreign.table").path("id").asText();
        assertEquals(403, send("GET", "/api/v1/assets", editor, other, null).statusCode());
        assertEquals(
                404,
                send(
                                "PUT",
                                "/api/v1/assets/" + foreignId,
                                editor,
                                workspace,
                                Map.of("name", "Hijack", "description", "", "version", 0))
                        .statusCode());
        assertEquals(
                404,
                send(
                                "DELETE",
                                "/api/v1/assets/" + foreignId + "?version=0",
                                editor,
                                workspace,
                                null)
                        .statusCode());
        assertEquals(1, list(admin, other).path("total").asInt());
    }

    @Test
    void existingTokensObserveMembershipRevocation() throws Exception {
        assertEquals(
                200,
                send(
                                "PUT",
                                "/api/v1/members/" + editorId,
                                admin,
                                workspace,
                                Map.of("role", "VIEWER"))
                        .statusCode());
        assertEquals(
                403,
                send("POST", "/api/v1/assets", editor, workspace, assetBody("Denied", "denied"))
                        .statusCode());
        assertEquals(
                200,
                send("DELETE", "/api/v1/members/" + editorId, admin, workspace, null).statusCode());
        assertEquals(403, send("GET", "/api/v1/assets", editor, workspace, null).statusCode());
    }

    @Test
    void deniedWritesDoNotCorruptFollowingRequests() throws Exception {
        for (int attempt = 0; attempt < 12; attempt++) {
            assertEquals(
                    403,
                    send(
                                    "POST",
                                    "/api/v1/assets",
                                    reader,
                                    workspace,
                                    assetBody("Denied", "denied." + attempt))
                            .statusCode());
            assertEquals(200, send("GET", "/api/v1/assets", reader, workspace, null).statusCode());
        }
    }

    @Test
    void staleVersionsCannotOverwriteOrDeleteNewChanges() throws Exception {
        String id = create(editor, workspace, "A", "concurrent.table").path("id").asText();
        var first =
                request(
                        "PUT",
                        "/api/v1/assets/" + id,
                        editor,
                        workspace,
                        Map.of("name", "First", "description", "", "version", 0));
        var second =
                request(
                        "PUT",
                        "/api/v1/assets/" + id,
                        editor,
                        workspace,
                        Map.of("name", "Second", "description", "", "version", 0));
        var a = HTTP.sendAsync(first, HttpResponse.BodyHandlers.ofString());
        var b = HTTP.sendAsync(second, HttpResponse.BodyHandlers.ofString());
        var statuses =
                List.of(a.join().statusCode(), b.join().statusCode()).stream().sorted().toList();
        assertEquals(List.of(200, 409), statuses);
        assertEquals(
                409,
                send("DELETE", "/api/v1/assets/" + id + "?version=0", editor, workspace, null)
                        .statusCode());
        assertEquals(1, list(editor, workspace).path("items").get(0).path("version").asLong());
    }

    @Test
    void uniquenessAndBoundParametersDoNotLeakData() throws Exception {
        create(editor, workspace, "One", "same.name");
        assertEquals(
                409,
                send("POST", "/api/v1/assets", editor, workspace, assetBody("Two", "same.name"))
                        .statusCode());
        String search =
                java.net.URLEncoder.encode("x' OR '1'='1", java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(
                0,
                json(send("GET", "/api/v1/assets?search=" + search, editor, workspace, null), 200)
                        .path("total")
                        .asLong());
    }

    @Test
    void paginationIsBoundedAndDeterministic() throws Exception {
        for (int i = 0; i < 3; i++) create(editor, workspace, "Asset " + i, "page." + i);
        JsonNode first =
                json(send("GET", "/api/v1/assets?page=1&size=2", editor, workspace, null), 200);
        JsonNode second =
                json(send("GET", "/api/v1/assets?page=2&size=2", editor, workspace, null), 200);
        assertEquals(3, first.path("total").asInt());
        assertEquals(2, first.path("items").size());
        assertEquals(1, second.path("items").size());
        assertNotEquals(
                first.path("items").get(0).path("id"), second.path("items").get(0).path("id"));
        assertEquals(
                400, send("GET", "/api/v1/assets?size=101", editor, workspace, null).statusCode());
        assertEquals(
                400,
                send("GET", "/api/v1/assets?page=invalid", editor, workspace, null).statusCode());
    }

    @Test
    void auditFailureRollsBackAssetWriteAcrossMappers() throws Exception {
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.execute(
                    "CREATE FUNCTION test_reject_audit() RETURNS trigger AS $$ BEGIN IF NEW.summary"
                        + " = '登记资产 Rollback' THEN RAISE EXCEPTION 'audit fixture failure'; END IF;"
                        + " RETURN NEW; END; $$ LANGUAGE plpgsql");
            statement.execute(
                    "CREATE TRIGGER test_audit_failure BEFORE INSERT ON cx_audit FOR EACH ROW"
                            + " EXECUTE FUNCTION test_reject_audit()");
        }
        try {
            var failure =
                    send(
                            "POST",
                            "/api/v1/assets",
                            editor,
                            workspace,
                            assetBody("Rollback", "rollback.table"));
            assertEquals(500, failure.statusCode());
            assertFalse(failure.body().contains("audit fixture failure"));
            assertEquals(
                    0,
                    list(editor, workspace).path("total").asInt(),
                    "Asset and audit must roll back together");
        } finally {
            try (var connection = database.getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DROP TRIGGER test_audit_failure ON cx_audit");
                statement.execute("DROP FUNCTION test_reject_audit()");
            }
        }
    }

    @Test
    void logoutInvalidatesSessionAndResponseOmitsPasswordHash() throws Exception {
        String temporary = login("reader");
        String response = send("GET", "/api/v1/auth/me", temporary, null, null).body();
        assertFalse(response.contains("password"));
        assertEquals(200, send("POST", "/api/v1/auth/logout", temporary, null, null).statusCode());
        assertEquals(401, send("GET", "/api/v1/auth/me", temporary, null, null).statusCode());
        reader = login("reader");
    }

    @Test
    void changedHostPolicyBlocksUseButAllowsExplicitConnectionRepair() throws Exception {
        var actor = currentAdmin();
        var connections =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        var source =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "host-policy",
                        "gravitino",
                        "http://127.0.0.1:8090",
                        "",
                        "lake",
                        "catalog",
                        true,
                        "Bearer test-only",
                        false);
        var tightened =
                new io.catalogx.core.connections.ConnectionService(
                        Solon.context()
                                .getBean(io.catalogx.core.connections.ConnectionRepository.class),
                        Solon.context().getBean(io.catalogx.core.connections.SecretBox.class),
                        Solon.context().getBean(io.catalogx.core.access.AccessService.class),
                        Solon.context().getBean(io.catalogx.spi.ProviderRegistry.class),
                        "approved-source.invalid",
                        false);
        assertEquals(
                400,
                assertThrows(
                                io.catalogx.core.DomainException.class,
                                () -> tightened.stored(actor, workspace, source.id()))
                        .status());
        assertThrows(
                io.catalogx.core.DomainException.class,
                () ->
                        tightened.save(
                                actor,
                                workspace,
                                source.id(),
                                source.version(),
                                source.name(),
                                source.provider(),
                                "http://approved-source.invalid:8090",
                                "",
                                "lake",
                                "catalog",
                                true,
                                null,
                                false));
        var repaired =
                tightened.save(
                        actor,
                        workspace,
                        source.id(),
                        source.version(),
                        source.name(),
                        source.provider(),
                        "http://approved-source.invalid:8090",
                        "",
                        "lake",
                        "catalog",
                        true,
                        null,
                        true);
        assertFalse(repaired.credentialConfigured());
        assertEquals(
                repaired.id(), tightened.stored(actor, workspace, repaired.id()).connection().id());
        tightened.delete(actor, workspace, repaired.id(), repaired.version());
    }

    @Test
    void ambiguousAndDeepJsonAreRejectedWithoutChangingAssets() throws Exception {
        long before = list(editor, workspace).path("total").asLong();
        for (String body :
                List.of(
                        "{\"name\":\"first\",\"name\":\"second\",\"qualifiedName\":\"duplicate.input\",\"kind\":\"TABLE\"}",
                        "{\"name\":\"trailing\",\"qualifiedName\":\"trailing.input\",\"kind\":\"TABLE\",\"description\":\"\"}{}",
                        "{\"name\":" + "[".repeat(70) + "0" + "]".repeat(70) + "}",
                        "{\"name\":" + "9".repeat(129) + "}")) {
            var template = request("POST", "/api/v1/assets", editor, workspace, null);
            var input =
                    HttpRequest.newBuilder(template.uri())
                            .timeout(Duration.ofSeconds(5))
                            .header("Authorization", "Bearer " + editor)
                            .header("X-Workspace-Id", workspace)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build();
            assertEquals(400, HTTP.send(input, HttpResponse.BodyHandlers.ofString()).statusCode());
        }
        assertEquals(before, list(editor, workspace).path("total").asLong());
    }

    @Test
    void malformedJsonAndMissingVersionsAreRejected() throws Exception {
        var malformed = request("POST", "/api/v1/assets", editor, workspace, null);
        malformed =
                HttpRequest.newBuilder(malformed.uri())
                        .header("Authorization", "Bearer " + editor)
                        .header("X-Workspace-Id", workspace)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{broken"))
                        .build();
        assertEquals(400, HTTP.send(malformed, HttpResponse.BodyHandlers.ofString()).statusCode());
        String id = create(editor, workspace, "Version", "version.table").path("id").asText();
        assertEquals(
                400,
                send(
                                "PUT",
                                "/api/v1/assets/" + id,
                                editor,
                                workspace,
                                Map.of("name", "New", "description", ""))
                        .statusCode());
        assertEquals(
                400,
                send(
                                "DELETE",
                                "/api/v1/members/"
                                        + json(
                                                        send(
                                                                "GET",
                                                                "/api/v1/auth/me",
                                                                admin,
                                                                null,
                                                                null),
                                                        200)
                                                .path("user")
                                                .path("id")
                                                .asText(),
                                admin,
                                workspace,
                                null)
                        .statusCode());
    }

    @Test
    void packagedSolonDescriptorsDiscoverBothProviders() throws Exception {
        JsonNode descriptors = json(send("GET", "/api/v1/providers", admin, null, null), 200);
        assertEquals(2, descriptors.size());
        assertEquals(
                "DISABLED",
                json(send("POST", "/api/v1/providers/gravitino/probe", admin, null, null), 200)
                        .path("state")
                        .asText());
        assertEquals(
                "DISABLED",
                json(send("POST", "/api/v1/providers/swanlake/probe", admin, null, null), 200)
                        .path("state")
                        .asText());
        assertEquals(
                403,
                send("POST", "/api/v1/providers/swanlake/probe", reader, null, null).statusCode());
    }

    @Test
    void actualResponsesMatchThePublishedContractFields() throws Exception {
        JsonNode schemas;
        try (var stream =
                PlatformIntegrationTest.class.getResourceAsStream("/catalogx.openapi.json")) {
            assertNotNull(stream);
            schemas = JSON.readTree(stream).path("components").path("schemas");
        }
        JsonNode asset = create(editor, workspace, "Contract", "contract.table");
        assertContractFields(schemas.path("Asset"), asset);
        JsonNode page = list(editor, workspace);
        assertContractFields(schemas.path("AssetPage"), page);
        JsonNode session = json(send("GET", "/api/v1/auth/me", admin, null, null), 200);
        assertContractFields(schemas.path("Session"), session);
        assertContractFields(schemas.path("Actor"), session.path("user"));
    }

    private static void assertContractFields(JsonNode schema, JsonNode value) {
        assertTrue(schema.isObject(), "Missing published schema");
        var expected = new java.util.HashSet<String>();
        schema.path("properties").fieldNames().forEachRemaining(expected::add);
        var actual = new java.util.HashSet<String>();
        value.fieldNames().forEachRemaining(actual::add);
        assertTrue(expected.containsAll(actual), "API contains unpublished fields");
        for (var required : schema.path("required"))
            assertTrue(
                    actual.contains(required.asText()),
                    "Missing required API field: " + required.asText());
    }

    @Test
    void flywayInstallsUpgradesAndReplaysWithoutDataLoss() throws Exception {
        Flyway initial =
                Flyway.configure()
                        .dataSource(database)
                        .schemas("upgrade_check")
                        .target("1")
                        .locations("classpath:db/migration")
                        .load();
        assertEquals(1, initial.migrate().migrationsExecuted);
        assertEquals(0, initial.migrate().migrationsExecuted);
        Flyway upgraded =
                Flyway.configure()
                        .dataSource(database)
                        .schemas("upgrade_check")
                        .locations("classpath:db/migration", "classpath:db/test-upgrade")
                        .load();
        assertTrue(upgraded.migrate().migrationsExecuted > 1);
        assertEquals(0, upgraded.migrate().migrationsExecuted);
        try (var connection = database.getConnection();
                var statement = connection.createStatement();
                var result =
                        statement.executeQuery("SELECT id FROM upgrade_check.upgrade_marker")) {
            assertTrue(result.next());
            assertEquals(42, result.getInt(1));
        }
    }

    @Test
    void flywayRejectsChangedPublishedMigration() throws Exception {
        Path scripts = Files.createTempDirectory("catalogx-migrations-");
        Path migration = scripts.resolve("V001__platform_foundation.sql");
        try (var stream =
                PlatformIntegrationTest.class.getResourceAsStream(
                        "/db/migration/V001__platform_foundation.sql")) {
            assertNotNull(stream);
            Files.copy(stream, migration);
        }
        Flyway flyway =
                Flyway.configure()
                        .dataSource(database)
                        .schemas("checksum_check")
                        .locations("filesystem:" + scripts)
                        .load();
        flyway.migrate();
        Files.writeString(
                migration, Files.readString(migration) + "\n-- changed published migration\n");
        assertThrows(FlywayValidateException.class, flyway::validate);
    }

    @Test
    void usersCanBePagedAndSearchedBeyondOneHundredAccounts() throws Exception {
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.executeUpdate(
                    "INSERT INTO cx_user (id,username,display_name,password_hash) SELECT"
                            + " 'bulk-id-'||n, 'bulk'||lpad(n::text,4,'0'), 'Bulk '||n, 'test-only'"
                            + " FROM generate_series(1,205) n");
        }
        var first =
                json(
                        send("GET", "/api/v1/users?search=bulk&page=1&size=100", admin, null, null),
                        200);
        assertEquals(205, first.path("total").asInt());
        assertEquals(100, first.path("items").size());
        var last =
                json(
                        send("GET", "/api/v1/users?search=bulk&page=3&size=100", admin, null, null),
                        200);
        assertEquals(5, last.path("items").size());
        var search = json(send("GET", "/api/v1/users?search=bulk0205", admin, null, null), 200);
        assertEquals("bulk-id-205", search.path("items").get(0).path("id").asText());
        assertEquals(
                200,
                send(
                                "PUT",
                                "/api/v1/members/bulk-id-205",
                                admin,
                                workspace,
                                Map.of("role", "VIEWER"))
                        .statusCode());
        assertEquals(400, send("GET", "/api/v1/users?size=101", admin, null, null).statusCode());
        assertEquals(403, send("GET", "/api/v1/users", editor, null, null).statusCode());
    }

    @Test
    void importedReferencesAreIdempotentAndCannotOverwriteManualAssets() throws Exception {
        var repository = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        var actor =
                Solon.context()
                        .getBean(io.catalogx.core.identity.AccountService.class)
                        .actor(editorId);
        var first =
                repository.importExternal(
                        workspace,
                        "orders",
                        "lake.demo.sales.orders",
                        "Imported",
                        "gravitino://lake/demo/sales/orders",
                        actor);
        var again =
                repository.importExternal(
                        workspace,
                        "orders",
                        "lake.demo.sales.orders",
                        "Imported",
                        "gravitino://lake/demo/sales/orders",
                        actor);
        assertEquals(first.id(), again.id());
        assertEquals("gravitino://lake/demo/sales/orders", first.source());
        assertThrows(
                io.catalogx.core.DomainException.class,
                () ->
                        repository.importExternal(
                                workspace,
                                "orders",
                                "lake.demo.sales.orders",
                                "",
                                "gravitino://other/demo/sales/orders",
                                actor));
        assertEquals(1, repository.assets(workspace, "lake.demo.sales.orders", 1, 20).total());
        assertEquals(
                403,
                send(
                                "POST",
                                "/api/v1/queries",
                                reader,
                                workspace,
                                Map.of("sql", "SELECT 1", "maxRows", 10))
                        .statusCode());
        assertEquals(
                403,
                send(
                                "POST",
                                "/api/v1/discovery/import",
                                editor,
                                workspace,
                                Map.of(
                                        "metalake",
                                        "lake",
                                        "catalog",
                                        "demo",
                                        "schema",
                                        "sales",
                                        "table",
                                        "orders"))
                        .statusCode());
    }

    @Test
    void savedAnalysesArePrivateVersionedAndWorkspaceScoped() throws Exception {
        String path = "/api/v1/analyses/saved";
        Map<String, Object> body = Map.of("name", "Revenue", "sql", "SELECT 42", "maxRows", 100);
        JsonNode saved = json(send("POST", path, admin, workspace, body), 201);
        String id = saved.path("id").asText();
        assertEquals(0, saved.path("version").asLong());
        assertEquals(403, send("GET", path, reader, workspace, null).statusCode());
        var repository =
                Solon.context().getBean(io.catalogx.core.analysis.AnalysisRepository.class);
        assertEquals(0, repository.saved(workspace, readerId, "", 1, 20).total());
        Map<String, Object> update =
                Map.of("name", "Updated", "sql", "SELECT 43", "maxRows", 20, "version", 0);
        assertEquals(
                1,
                json(send("PUT", path + "/" + id, admin, workspace, update), 200)
                        .path("version")
                        .asLong());
        assertEquals(409, send("PUT", path + "/" + id, admin, workspace, update).statusCode());
        assertEquals(
                1,
                json(send("GET", path + "?search=Updated", admin, workspace, null), 200)
                        .path("total")
                        .asInt());
        assertEquals(
                409,
                send("DELETE", path + "/" + id + "?version=0", admin, workspace, null)
                        .statusCode());
        assertEquals(
                200,
                send("DELETE", path + "/" + id + "?version=1", admin, workspace, null)
                        .statusCode());
        assertEquals(0, json(send("GET", path, admin, workspace, null), 200).path("total").asInt());
    }

    @Test
    void analysisAuditFailureRollsBackAndQueryTerminalStateIsCompareAndSet() throws Exception {
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.execute(
                    "CREATE FUNCTION reject_analysis_audit() RETURNS trigger AS $$ BEGIN IF"
                        + " NEW.summary = '保存分析 RollbackAnalysis' THEN RAISE EXCEPTION 'analysis"
                        + " audit fixture'; END IF; RETURN NEW; END; $$ LANGUAGE plpgsql");
            statement.execute(
                    "CREATE TRIGGER reject_analysis_audit BEFORE INSERT ON cx_audit FOR EACH ROW"
                            + " EXECUTE FUNCTION reject_analysis_audit()");
        }
        try {
            var response =
                    send(
                            "POST",
                            "/api/v1/analyses/saved",
                            admin,
                            workspace,
                            Map.of("name", "RollbackAnalysis", "sql", "SELECT 1", "maxRows", 10));
            assertEquals(500, response.statusCode());
            assertFalse(response.body().contains("analysis audit fixture"));
            assertEquals(
                    0,
                    json(send("GET", "/api/v1/analyses/saved", admin, workspace, null), 200)
                            .path("total")
                            .asInt());
        } finally {
            try (var connection = database.getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DROP TRIGGER reject_analysis_audit ON cx_audit");
                statement.execute("DROP FUNCTION reject_analysis_audit()");
            }
        }
        var actor = currentAdmin();
        var repository =
                Solon.context().getBean(io.catalogx.core.analysis.AnalysisRepository.class);
        String id = UUID.randomUUID().toString();
        repository.beginRun(
                new io.catalogx.core.analysis.AnalysisRepository.Run(
                        id,
                        workspace,
                        actor.id(),
                        "SELECT private_text",
                        10,
                        "RUNNING",
                        java.time.Instant.now(),
                        null,
                        0,
                        false,
                        ""),
                actor);
        assertTrue(
                repository.finishRun(
                        workspace,
                        id,
                        actor,
                        "CANCELLED",
                        0,
                        false,
                        "cancelled",
                        java.time.Instant.now()));
        assertFalse(
                repository.finishRun(
                        workspace, id, actor, "SUCCEEDED", 1, false, "", java.time.Instant.now()));
        JsonNode history =
                json(
                        send(
                                "GET",
                                "/api/v1/analyses/history?state=CANCELLED",
                                admin,
                                workspace,
                                null),
                        200);
        assertEquals(1, history.path("total").asInt());
        assertEquals("SELECT private_text", history.path("items").get(0).path("sql").asText());
        assertFalse(
                json(send("GET", "/api/v1/queries/" + id, admin, workspace, null), 200)
                        .path("resultAvailable")
                        .asBoolean());
        assertEquals(
                410,
                send("GET", "/api/v1/queries/" + id + "/results", admin, workspace, null)
                        .statusCode());
        assertTrue(repository.run(workspace, id, readerId).isEmpty());
    }

    @Test
    void queryBindingsAreVersionedAndPreviewQuotesEveryIdentifier() throws Exception {
        var actor = currentAdmin();
        var assets = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        var asset =
                assets.importExternal(
                        workspace,
                        "quoted",
                        "lake.catalog.s.t",
                        "",
                        "gravitino://lake/catalog/s%22ch/t%22ab",
                        actor);
        Map<String, Object> input = Map.of("assetId", asset.id(), "maxRows", 25);
        assertEquals(
                409,
                send("POST", "/api/v1/analyses/preview", admin, workspace, input).statusCode());
        String path = "/api/v1/analyses/bindings";
        Map<String, Object> binding =
                Map.of("metalake", "lake", "catalog", "catalog", "queryCatalog", "alias\"name");
        JsonNode row = json(send("POST", path, admin, workspace, binding), 201);
        assertEquals(409, send("POST", path, admin, workspace, binding).statusCode());
        String sql =
                json(send("POST", "/api/v1/analyses/preview", admin, workspace, input), 200)
                        .path("sql")
                        .asText();
        assertEquals("SELECT * FROM \"alias\"\"name\".\"s\"\"ch\".\"t\"\"ab\" LIMIT 25", sql);
        String id = row.path("id").asText();
        assertEquals(
                409,
                send("DELETE", path + "/" + id + "?version=9", admin, workspace, null)
                        .statusCode());
        assertEquals(403, send("GET", path, reader, workspace, null).statusCode());
        assertEquals(
                200,
                send("DELETE", path + "/" + id + "?version=0", admin, workspace, null)
                        .statusCode());
        var typed =
                assets.importTypedExternal(
                        workspace,
                        "model",
                        "model:lake.catalog.schema.model",
                        "MODEL",
                        "",
                        "gravitino+model://lake/catalog/schema/model",
                        actor);
        assertEquals("MODEL", typed.kind());
        assertEquals(
                400,
                send(
                                "POST",
                                "/api/v1/analyses/preview",
                                admin,
                                workspace,
                                Map.of("assetId", typed.id()))
                        .statusCode());
    }

    @Test
    void metadataOperationsAreDurableReconciledAndDoNotStoreSecretBodies() throws Exception {
        JsonNode manifest = json(send("GET", "/api/v1/catalog/operations", admin, null, null), 200);
        assertEquals(157, manifest.path("operations").size());
        var repository =
                Solon.context().getBean(io.catalogx.core.analysis.AnalysisRepository.class);
        var actor = currentAdmin();
        var operation = repository.beginOperation(workspace, actor, "createCatalog");
        repository.finishOperation(workspace, actor, operation.id(), "UNKNOWN", "核对远端状态");
        assertEquals(
                403, send("GET", "/api/v1/catalog/journal", reader, workspace, null).statusCode());
        String path = "/api/v1/catalog/journal/" + operation.id() + "/resolve";
        Map<String, String> resolution = Map.of("state", "SUCCEEDED", "message", "已检查上游对象");
        assertEquals(200, send("POST", path, admin, workspace, resolution).statusCode());
        assertEquals(409, send("POST", path, admin, workspace, resolution).statusCode());
        assertEquals(
                "SUCCEEDED",
                json(send("GET", "/api/v1/catalog/journal", admin, workspace, null), 200)
                        .path("items")
                        .get(0)
                        .path("state")
                        .asText());
        JsonNode failure =
                json(
                        send(
                                "POST",
                                "/api/v1/catalog/execute",
                                admin,
                                workspace,
                                Map.of(
                                        "operationId",
                                        "createMetalake",
                                        "body",
                                        Map.of(
                                                "name",
                                                "lake",
                                                "properties",
                                                Map.of("password", "must-not-persist")))),
                        503);
        assertFalse(failure.toString().contains("must-not-persist"));
        assertFalse(
                json(send("GET", "/api/v1/audit", admin, workspace, null), 200)
                        .toString()
                        .contains("must-not-persist"));
    }

    private static io.catalogx.core.identity.Actor currentAdmin() throws Exception {
        var user = json(send("GET", "/api/v1/auth/me", admin, null, null), 200).path("user");
        return new io.catalogx.core.identity.Actor(
                user.path("id").asText(), user.path("displayName").asText(), true);
    }

    private io.catalogx.core.sync.SyncRepository syncRepository() {
        return Solon.context().getBean(io.catalogx.core.sync.SyncRepository.class);
    }

    private io.catalogx.core.sync.SyncRepository.Task syncTask() throws Exception {
        return Solon.context()
                .getBean(io.catalogx.core.sync.SyncService.class)
                .save(
                        currentAdmin(),
                        workspace,
                        null,
                        null,
                        "Orders",
                        "lake",
                        "cat",
                        "sales",
                        List.of("TABLE"),
                        0,
                        true);
    }

    private static io.catalogx.core.sync.SyncRepository.External external(
            String name, String comment) {
        return new io.catalogx.core.sync.SyncRepository.External(
                "gravitino://lake/cat/sales/" + name,
                "lake.cat.sales." + name,
                name,
                "TABLE",
                comment);
    }

    private io.catalogx.core.sync.SyncRepository.Run plan(
            io.catalogx.core.sync.SyncRepository.Task task,
            List<io.catalogx.core.sync.SyncRepository.External> snapshot)
            throws Exception {
        var repository = syncRepository();
        var actor = currentAdmin();
        var run = repository.begin(task, actor);
        repository.complete(task, run, actor, snapshot);
        return repository.run(workspace, run.id()).orElseThrow();
    }

    @Test
    void syncPlanNeedsConfirmationPreservesBusinessDescriptionsAndNeverDeletesMissingAssets()
            throws Exception {
        var repository = syncRepository();
        var actor = currentAdmin();
        var task = syncTask();
        var first = plan(task, List.of(external("orders", "upstream v1")));
        assertEquals("READY", first.state());
        assertEquals(1, first.newCount());
        assertEquals(0, list(admin, workspace).path("total").asInt());
        assertEquals("APPLIED", repository.apply(workspace, first.id(), actor).state());
        var assets = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        var asset = assets.assets(workspace, "orders", 1, 20).items().getFirst();
        assertEquals("upstream v1", asset.description());
        assertEquals(
                "PRESENT", repository.observation(workspace, asset.id()).orElseThrow().state());
        assets.updateAsset(
                workspace,
                asset.id(),
                asset.version(),
                "业务订单",
                "local business description",
                actor);
        var changed = plan(task, List.of(external("orders", "upstream v2")));
        assertEquals(1, changed.updatedCount());
        repository.apply(workspace, changed.id(), actor);
        assertEquals(
                "local business description",
                assets.asset(workspace, asset.id()).orElseThrow().description());
        assertEquals(
                "upstream v2",
                repository.observation(workspace, asset.id()).orElseThrow().description());
        var missing = plan(task, List.of());
        assertEquals(1, missing.missingCount());
        repository.apply(workspace, missing.id(), actor);
        assertTrue(assets.asset(workspace, asset.id()).isPresent());
        assertEquals(
                "MISSING", repository.observation(workspace, asset.id()).orElseThrow().state());
        assertEquals(
                200,
                send("GET", "/api/v1/sync/observations/" + asset.id(), reader, workspace, null)
                        .statusCode());
        assertEquals(
                409,
                send("POST", "/api/v1/sync/runs/" + missing.id() + "/apply", admin, workspace, null)
                        .statusCode());
    }

    @Test
    void syncTaskAndPlanBoundariesRejectStaleVersionsForeignWorkspacesAndConflictingSources()
            throws Exception {
        var task = syncTask();
        String path = "/api/v1/sync/tasks/" + task.id();
        assertEquals(403, send("GET", "/api/v1/sync/tasks", reader, workspace, null).statusCode());
        var body =
                Map.of(
                        "name",
                        "Updated",
                        "metalake",
                        "lake",
                        "catalog",
                        "cat",
                        "schema",
                        "sales",
                        "kinds",
                        List.of("TABLE"),
                        "intervalSeconds",
                        0,
                        "enabled",
                        true,
                        "version",
                        99);
        assertEquals(409, send("PUT", path, admin, workspace, body).statusCode());
        var actor = currentAdmin();
        var assets = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        assets.createAsset(
                workspace, "manual", "lake.cat.sales.orders", "TABLE", "business", actor);
        var run = plan(task, List.of(external("orders", "external")));
        assertEquals(1, run.conflictCount());
        assertEquals(
                409,
                send("POST", "/api/v1/sync/runs/" + run.id() + "/apply", admin, workspace, null)
                        .statusCode());
        assertEquals(409, send("DELETE", path + "?version=0", admin, workspace, null).statusCode());
        assertEquals(409, send("POST", path + "/runs", admin, workspace, null).statusCode());
        var other =
                json(
                                send(
                                        "POST",
                                        "/api/v1/workspaces",
                                        admin,
                                        null,
                                        Map.of(
                                                "name",
                                                "Other sync space",
                                                "slug",
                                                "sync-" + UUID.randomUUID())),
                                201)
                        .path("id")
                        .asText();
        assertEquals(
                404, send("GET", "/api/v1/sync/runs/" + run.id(), admin, other, null).statusCode());
        assertEquals(
                404,
                send("POST", "/api/v1/sync/runs/" + run.id() + "/apply", admin, other, null)
                        .statusCode());
        assertEquals(
                200,
                send("POST", "/api/v1/sync/runs/" + run.id() + "/cancel", admin, workspace, null)
                        .statusCode());
        assertEquals(200, send("DELETE", path + "?version=0", admin, workspace, null).statusCode());
        assertEquals("CANCELLED", syncRepository().run(workspace, run.id()).orElseThrow().state());
    }

    @Test
    void syncConfirmationIsAtomicWithAuditAndRejectsEditsAfterPreview() throws Exception {
        var task = syncTask();
        var actor = currentAdmin();
        var repository = syncRepository();
        var run = plan(task, List.of(external("orders", "source")));
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.execute(
                    "CREATE FUNCTION reject_sync_audit() RETURNS trigger AS $$ BEGIN IF NEW.action"
                        + " = 'SYNC_PLAN_APPLIED' THEN RAISE EXCEPTION 'sync audit fixture'; END"
                        + " IF; RETURN NEW; END; $$ LANGUAGE plpgsql");
            statement.execute(
                    "CREATE TRIGGER reject_sync_audit BEFORE INSERT ON cx_audit FOR EACH ROW"
                            + " EXECUTE FUNCTION reject_sync_audit()");
        }
        try {
            assertEquals(
                    500,
                    send("POST", "/api/v1/sync/runs/" + run.id() + "/apply", admin, workspace, null)
                            .statusCode());
            assertEquals(0, list(admin, workspace).path("total").asInt());
            assertEquals("READY", repository.run(workspace, run.id()).orElseThrow().state());
            try (var connection = database.getConnection();
                    var statement =
                            connection.prepareStatement(
                                    "SELECT count(*) FROM cx_asset_observation WHERE"
                                            + " workspace_id=?")) {
                statement.setString(1, workspace);
                try (var rows = statement.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                }
            }
        } finally {
            try (var connection = database.getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DROP TRIGGER reject_sync_audit ON cx_audit");
                statement.execute("DROP FUNCTION reject_sync_audit()");
            }
        }
        repository.apply(workspace, run.id(), actor);
        var assets = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        var asset = assets.assets(workspace, "orders", 1, 20).items().getFirst();
        var stale = plan(task, List.of(external("orders", "new source")));
        assets.updateAsset(
                workspace,
                asset.id(),
                asset.version(),
                asset.name(),
                "edited after preview",
                actor);
        assertEquals(
                409,
                send("POST", "/api/v1/sync/runs/" + stale.id() + "/apply", admin, workspace, null)
                        .statusCode());
        assertEquals(
                "source",
                repository.observation(workspace, asset.id()).orElseThrow().description());
    }

    @Test
    void failedOrCancelledScansCannotPublishMissingOrLateResultsAndExpiredLeasesRecover()
            throws Exception {
        var task = syncTask();
        var actor = currentAdmin();
        var repository = syncRepository();
        var cancelled = repository.begin(task, actor);
        repository.finish(workspace, cancelled.id(), actor, "CANCELLED", "cancelled");
        assertThrows(
                io.catalogx.core.DomainException.class,
                () ->
                        repository.complete(
                                task, cancelled, actor, List.of(external("late", "late"))));
        assertEquals(0, list(admin, workspace).path("total").asInt());
        var orphan = repository.begin(task, actor);
        try (var connection = database.getConnection();
                var statement =
                        connection.prepareStatement(
                                "UPDATE cx_sync_run SET lease_until=now()-interval '1 second' WHERE"
                                        + " id=?")) {
            statement.setString(1, orphan.id());
            statement.executeUpdate();
        }
        repository.expire(java.time.Instant.now());
        assertEquals("INTERRUPTED", repository.run(workspace, orphan.id()).orElseThrow().state());
        var duplicate = repository.begin(task, actor);
        assertThrows(
                io.catalogx.core.DomainException.class,
                () ->
                        repository.complete(
                                task,
                                duplicate,
                                actor,
                                List.of(external("same", "1"), external("same", "2"))));
        assertEquals(0, repository.changes(workspace, duplicate.id(), 1, 20).total());
        repository.finish(workspace, duplicate.id(), actor, "FAILED", "invalid complete list");
    }

    @Test
    void syncPublicContractAndValidationMatchPublishedTypes() throws Exception {
        var body =
                Map.of(
                        "name",
                        "HTTP Task",
                        "metalake",
                        "lake",
                        "catalog",
                        "cat",
                        "schema",
                        "sales",
                        "kinds",
                        List.of("TABLE"),
                        "intervalSeconds",
                        0,
                        "enabled",
                        true);
        var task = json(send("POST", "/api/v1/sync/tasks", admin, workspace, body), 201);
        JsonNode schemas;
        try (var input =
                PlatformIntegrationTest.class.getResourceAsStream("/catalogx.openapi.json")) {
            schemas = JSON.readTree(input).path("components").path("schemas");
        }
        assertContractFields(schemas.path("SyncTask"), task);
        var invalid = new java.util.HashMap<String, Object>(body);
        invalid.put("intervalSeconds", 1);
        assertEquals(
                400, send("POST", "/api/v1/sync/tasks", admin, workspace, invalid).statusCode());
        invalid.put("intervalSeconds", 300.5);
        assertEquals(
                400, send("POST", "/api/v1/sync/tasks", admin, workspace, invalid).statusCode());
        invalid.put("intervalSeconds", 0);
        invalid.put("kinds", java.util.Arrays.asList((String) null));
        assertEquals(
                400, send("POST", "/api/v1/sync/tasks", admin, workspace, invalid).statusCode());
        var run =
                syncRepository()
                        .begin(
                                syncRepository()
                                        .task(workspace, task.path("id").asText())
                                        .orElseThrow(),
                                currentAdmin());
        assertContractFields(
                schemas.path("SyncRun"),
                json(send("GET", "/api/v1/sync/runs/" + run.id(), admin, workspace, null), 200));
        syncRepository()
                .finish(workspace, run.id(), currentAdmin(), "CANCELLED", "fixture cleanup");
    }

    private static final class SyncSource implements io.catalogx.spi.CatalogProvider {
        volatile List<String> names = List.of("async_orders");
        volatile boolean fail;
        volatile java.util.concurrent.CountDownLatch entered, release;

        public io.catalogx.spi.ProviderDescriptor descriptor() {
            return new io.catalogx.spi.ProviderDescriptor(
                    "gravitino",
                    "test",
                    io.catalogx.spi.ProviderDescriptor.Kind.CATALOG,
                    java.util.Set.of(
                            io.catalogx.spi.ProviderDescriptor.Capability.CATALOG_DISCOVERY),
                    true);
        }

        public io.catalogx.spi.ProviderHealth probe() {
            return new io.catalogx.spi.ProviderHealth(
                    io.catalogx.spi.ProviderHealth.State.AVAILABLE,
                    "test",
                    java.time.Instant.now());
        }

        public List<CatalogReference> listCatalogs(String lake) {
            return List.of();
        }

        public List<String> listSchemas(String lake, String catalog) {
            return List.of("sales");
        }

        public List<String> listTables(String lake, String catalog, String schema) {
            return names;
        }

        public TableReference loadTable(String lake, String catalog, String schema, String name) {
            if (entered != null) {
                entered.countDown();
                try {
                    assertTrue(release.await(4, java.util.concurrent.TimeUnit.SECONDS));
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new io.catalogx.spi.ProviderException("interrupted");
                }
            }
            if (fail && name.equals(names.getLast()))
                throw new io.catalogx.spi.ProviderException("partial source failure");
            return new TableReference(name, "source description");
        }
    }

    private io.catalogx.server.runtime.CatalogSyncCoordinator scanner(SyncSource source) {
        var registry = new io.catalogx.server.runtime.DefaultProviderRegistry();
        registry.register(source);
        var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        var access = new io.catalogx.core.access.AccessService(catalog);
        return new io.catalogx.server.runtime.CatalogSyncCoordinator(
                syncRepository(),
                new io.catalogx.core.sync.SyncService(syncRepository(), access),
                catalog,
                new io.catalogx.core.assets.CatalogImportService(registry, access, catalog),
                false);
    }

    private io.catalogx.core.sync.SyncRepository.Run awaitScan(String id) throws Exception {
        for (int i = 0; i < 300; i++) {
            var run = syncRepository().run(workspace, id).orElseThrow();
            if (!run.state().equals("SCANNING")) return run;
            Thread.sleep(10);
        }
        throw new AssertionError("Scan did not complete");
    }

    @Test
    void asynchronousScannerPublishesOnlyCompleteSnapshotsAndCancellationRejectsLateResults()
            throws Exception {
        var actor = currentAdmin();
        var task = syncTask();
        var source = new SyncSource();
        try (var scanner = scanner(source)) {
            String id = scanner.start(actor, workspace, task.id()).id();
            assertEquals("READY", awaitScan(id).state());
            syncRepository().apply(workspace, id, actor);
            assertEquals(1, list(admin, workspace).path("total").asInt());
        }
        source.fail = true;
        source.names = List.of("new_good", "broken");
        try (var scanner = scanner(source)) {
            String id = scanner.start(actor, workspace, task.id()).id();
            assertEquals("FAILED", awaitScan(id).state());
            assertEquals(0, syncRepository().changes(workspace, id, 1, 20).total());
            assertEquals(1, list(admin, workspace).path("total").asInt());
        }
        source.fail = false;
        source.names = List.of("async_orders");
        source.entered = new java.util.concurrent.CountDownLatch(1);
        source.release = new java.util.concurrent.CountDownLatch(1);
        try (var scanner = scanner(source)) {
            String id = scanner.start(actor, workspace, task.id()).id();
            assertTrue(source.entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(
                    429,
                    assertThrows(
                                    io.catalogx.core.DomainException.class,
                                    () -> scanner.start(actor, workspace, task.id()))
                            .status());
            syncRepository().finish(workspace, id, actor, "CANCELLED", "cancelled");
            source.release.countDown();
            assertEquals("CANCELLED", awaitScan(id).state());
        } finally {
            source.release.countDown();
        }
        assertEquals(1, list(admin, workspace).path("total").asInt());
    }

    @Test
    void schedulerClaimsDueTasksOnceAndPausesWhenItsOwnerLosesAuthority() throws Exception {
        var actor = currentAdmin();
        var service = Solon.context().getBean(io.catalogx.core.sync.SyncService.class);
        var task =
                service.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "Scheduled",
                        "lake",
                        "cat",
                        "sales",
                        List.of("TABLE"),
                        300,
                        true);
        try (var connection = database.getConnection();
                var statement =
                        connection.prepareStatement(
                                "UPDATE cx_sync_task SET next_scan_at=now()-interval '1 second'"
                                        + " WHERE id=?")) {
            statement.setString(1, task.id());
            statement.executeUpdate();
        }
        try (var scanner = scanner(new SyncSource())) {
            scanner.tick();
            var runs = syncRepository().runs(workspace, task.id(), 1, 20);
            assertEquals(1, runs.total());
            assertEquals("READY", awaitScan(runs.items().getFirst().id()).state());
            scanner.tick();
            assertEquals(1, syncRepository().runs(workspace, task.id(), 1, 20).total());
            syncRepository()
                    .finish(workspace, runs.items().getFirst().id(), actor, "CANCELLED", "discard");
        }
        var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        String userId = UUID.randomUUID().toString();
        catalog.createUser(
                new io.catalogx.core.identity.UserAccount(
                        userId, "sync-" + userId, "Sync owner", "test-only", true, true),
                actor);
        catalog.setMembership(
                workspace, userId, io.catalogx.core.workspace.Workspace.Role.OWNER, actor);
        var owner = new io.catalogx.core.identity.Actor(userId, "Sync owner", true);
        task =
                service.save(
                        owner,
                        workspace,
                        task.id(),
                        task.version(),
                        "Scheduled",
                        "lake",
                        "cat",
                        "sales",
                        List.of("TABLE"),
                        300,
                        true);
        try (var connection = database.getConnection();
                var statement =
                        connection.prepareStatement(
                                "UPDATE cx_user SET enabled=FALSE WHERE id=?")) {
            statement.setString(1, userId);
            statement.executeUpdate();
        }
        try (var connection = database.getConnection();
                var statement =
                        connection.prepareStatement(
                                "UPDATE cx_sync_task SET next_scan_at=now()-interval '1 second'"
                                        + " WHERE id=?")) {
            statement.setString(1, task.id());
            statement.executeUpdate();
        }
        try (var scanner = scanner(new SyncSource())) {
            scanner.tick();
        }
        assertFalse(syncRepository().task(workspace, task.id()).orElseThrow().enabled());
        assertEquals(1, syncRepository().runs(workspace, task.id(), 1, 20).total());
    }

    @Test
    void concurrentSyncConfirmationCommitsExactlyOnce() throws Exception {
        var task = syncTask();
        var run = plan(task, List.of(external("once", "source")));
        var actor = currentAdmin();
        var repository = syncRepository();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var operation =
                    (java.util.concurrent.Callable<Integer>)
                            () -> {
                                gate.await();
                                try {
                                    repository.apply(workspace, run.id(), actor);
                                    return 200;
                                } catch (io.catalogx.core.DomainException error) {
                                    return error.status();
                                }
                            };
            var first = pool.submit(operation);
            var second = pool.submit(operation);
            gate.countDown();
            assertEquals(java.util.Set.of(200, 409), java.util.Set.of(first.get(), second.get()));
        }
        assertEquals(1, list(admin, workspace).path("total").asInt());
        assertEquals(
                1,
                Solon.context()
                        .getBean(io.catalogx.core.CatalogRepository.class)
                        .audit(workspace, 1, 100)
                        .items()
                        .stream()
                        .filter(a -> a.action().equals("SYNC_PLAN_APPLIED"))
                        .count());
    }

    @Test
    void overlappingSyncPlansFenceStaleObservationsAndSelectedTypesBoundMissingDetection()
            throws Exception {
        var repository = syncRepository();
        var actor = currentAdmin();
        var service = Solon.context().getBean(io.catalogx.core.sync.SyncService.class);
        var task = syncTask();
        repository.apply(workspace, plan(task, List.of(external("orders", "v1"))).id(), actor);
        var second =
                service.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "Overlapping",
                        "lake",
                        "cat",
                        "sales",
                        List.of("TABLE"),
                        0,
                        true);
        var stale = plan(second, List.of(external("orders", "stale")));
        var current = plan(task, List.of(external("orders", "v2")));
        repository.apply(workspace, current.id(), actor);
        assertEquals(
                409,
                assertThrows(
                                io.catalogx.core.DomainException.class,
                                () -> repository.apply(workspace, stale.id(), actor))
                        .status());
        repository.finish(workspace, stale.id(), actor, "CANCELLED", "discard stale");
        var modelTask =
                service.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "Models",
                        "lake",
                        "cat",
                        "sales",
                        List.of("MODEL"),
                        0,
                        true);
        var model =
                new io.catalogx.core.sync.SyncRepository.External(
                        "gravitino+model://lake/cat/sales/predictor",
                        "model:lake.cat.sales.predictor",
                        "predictor",
                        "MODEL",
                        "model comment");
        var modelPlan = plan(modelTask, List.of(model));
        assertEquals(0, modelPlan.missingCount());
        repository.apply(workspace, modelPlan.id(), actor);
        var assets =
                Solon.context()
                        .getBean(io.catalogx.core.CatalogRepository.class)
                        .assets(workspace, "", 1, 20)
                        .items();
        assertEquals(2, assets.size());
        for (var asset : assets)
            assertEquals(
                    "PRESENT", repository.observation(workspace, asset.id()).orElseThrow().state());
    }

    @Test
    void authorityRevokedDuringReadStopsTheScanAndPausesItsSchedule() throws Exception {
        var actor = currentAdmin();
        var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        String userId = UUID.randomUUID().toString();
        catalog.createUser(
                new io.catalogx.core.identity.UserAccount(
                        userId, "scan-" + userId, "Scan owner", "test-only", true, true),
                actor);
        catalog.setMembership(
                workspace, userId, io.catalogx.core.workspace.Workspace.Role.OWNER, actor);
        var owner = new io.catalogx.core.identity.Actor(userId, "Scan owner", true);
        var service = Solon.context().getBean(io.catalogx.core.sync.SyncService.class);
        var task =
                service.save(
                        owner,
                        workspace,
                        null,
                        null,
                        "Revoked",
                        "lake",
                        "cat",
                        "sales",
                        List.of("TABLE"),
                        300,
                        true);
        var source = new SyncSource();
        source.entered = new java.util.concurrent.CountDownLatch(1);
        source.release = new java.util.concurrent.CountDownLatch(1);
        try (var scanner = scanner(source)) {
            String id = scanner.start(owner, workspace, task.id()).id();
            assertTrue(source.entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
            try (var connection = database.getConnection();
                    var statement =
                            connection.prepareStatement(
                                    "UPDATE cx_user SET enabled=FALSE WHERE id=?")) {
                statement.setString(1, userId);
                statement.executeUpdate();
            }
            source.release.countDown();
            assertEquals("FAILED", awaitScan(id).state());
            for (int i = 0;
                    i < 100 && syncRepository().task(workspace, task.id()).orElseThrow().enabled();
                    i++) Thread.sleep(10);
            assertFalse(syncRepository().task(workspace, task.id()).orElseThrow().enabled());
            assertEquals(0, syncRepository().changes(workspace, id, 1, 20).total());
        } finally {
            source.release.countDown();
        }
        assertEquals(0, list(admin, workspace).path("total").asInt());
    }

    private record Identity(String id, String username, String token) {}

    private Identity identity(boolean force) throws Exception {
        String username = "identity-" + UUID.randomUUID();
        String id =
                json(
                                send(
                                        "POST",
                                        "/api/v1/users",
                                        admin,
                                        null,
                                        Map.of(
                                                "username",
                                                username,
                                                "displayName",
                                                "Lifecycle user",
                                                "password",
                                                PASSWORD,
                                                "requirePasswordChange",
                                                force)),
                                201)
                        .path("id")
                        .asText();
        return new Identity(id, username, loginAs(username, PASSWORD).path("token").asText());
    }

    private static JsonNode loginAs(String username, String password) throws Exception {
        return json(
                send(
                        "POST",
                        "/api/v1/auth/login",
                        null,
                        null,
                        Map.of("username", username, "password", password)),
                200);
    }

    private io.catalogx.core.identity.UserAccount account(String id) {
        return Solon.context()
                .getBean(io.catalogx.core.CatalogRepository.class)
                .userById(id)
                .orElseThrow();
    }

    private HttpResponse<String> manage(
            String token, String id, boolean enabled, boolean administrator, long version)
            throws Exception {
        return send(
                "PUT",
                "/api/v1/users/" + id,
                token,
                null,
                Map.of(
                        "displayName",
                        "Lifecycle user",
                        "enabled",
                        enabled,
                        "administrator",
                        administrator,
                        "version",
                        version));
    }

    @Test
    void accountProfileIsPrivateVersionedAndNeverExposesCredentials() throws Exception {
        var user = identity(false);
        var profile = json(send("GET", "/api/v1/auth/profile", user.token(), null, null), 200);
        assertFalse(profile.has("passwordHash"));
        assertFalse(profile.has("authVersion"));
        assertEquals(0, profile.path("version").asLong());
        assertEquals(
                200,
                send(
                                "PUT",
                                "/api/v1/auth/profile",
                                user.token(),
                                null,
                                Map.of("displayName", "Renamed user", "version", 0))
                        .statusCode());
        assertEquals(
                409,
                send(
                                "PUT",
                                "/api/v1/auth/profile",
                                user.token(),
                                null,
                                Map.of("displayName", "Stale", "version", 0))
                        .statusCode());
        assertEquals(
                "Renamed user",
                json(send("GET", "/api/v1/auth/me", user.token(), null, null), 200)
                        .path("user")
                        .path("displayName")
                        .asText());
        assertEquals(403, manage(user.token(), user.id(), true, true, 1).statusCode());
        assertEquals(
                403, send("GET", "/api/v1/users/audit", user.token(), null, null).statusCode());
    }

    @Test
    void disabledAndReenabledAccountsCannotReuseAnyOldLogin() throws Exception {
        var user = identity(false);
        assertEquals(200, manage(admin, user.id(), false, false, 0).statusCode());
        assertEquals(401, send("GET", "/api/v1/auth/me", user.token(), null, null).statusCode());
        assertEquals(
                401,
                send(
                                "POST",
                                "/api/v1/auth/login",
                                null,
                                null,
                                Map.of("username", user.username(), "password", PASSWORD))
                        .statusCode());
        assertEquals(200, manage(admin, user.id(), true, false, 1).statusCode());
        assertEquals(401, send("GET", "/api/v1/auth/me", user.token(), null, null).statusCode());
        assertEquals(
                200,
                send(
                                "GET",
                                "/api/v1/auth/me",
                                loginAs(user.username(), PASSWORD).path("token").asText(),
                                null,
                                null)
                        .statusCode());
        assertEquals(2, account(user.id()).authVersion());
    }

    @Test
    void platformRoleChangesRequireFreshLoginAndNeverGrantWorkspaceOwnership() throws Exception {
        var user = identity(false);
        assertEquals(200, manage(admin, user.id(), true, true, 0).statusCode());
        assertEquals(401, send("GET", "/api/v1/users", user.token(), null, null).statusCode());
        String elevated = loginAs(user.username(), PASSWORD).path("token").asText();
        assertEquals(200, send("GET", "/api/v1/users", elevated, null, null).statusCode());
        assertEquals(403, send("GET", "/api/v1/assets", elevated, workspace, null).statusCode());
        assertEquals(200, manage(admin, user.id(), true, false, 1).statusCode());
        assertEquals(401, send("GET", "/api/v1/users", elevated, null, null).statusCode());
        assertEquals(
                403,
                send(
                                "GET",
                                "/api/v1/users",
                                loginAs(user.username(), PASSWORD).path("token").asText(),
                                null,
                                null)
                        .statusCode());
    }

    @Test
    void resetPasswordsForceRestrictedLoginUntilSelfChangeThenRevokeTemporarySessions()
            throws Exception {
        var user = identity(false);
        String temporary = PASSWORD + "-temporary", permanent = PASSWORD + "-permanent";
        assertEquals(
                200,
                send(
                                "PUT",
                                "/api/v1/members/" + user.id(),
                                admin,
                                workspace,
                                Map.of("role", "EDITOR"))
                        .statusCode());
        var reset =
                json(
                        send(
                                "POST",
                                "/api/v1/users/" + user.id() + "/password",
                                admin,
                                null,
                                Map.of("newPassword", temporary, "version", 0)),
                        200);
        assertTrue(reset.path("mustChangePassword").asBoolean());
        assertFalse(reset.toString().contains(temporary));
        assertEquals(401, send("GET", "/api/v1/auth/me", user.token(), null, null).statusCode());
        var login = loginAs(user.username(), temporary);
        assertTrue(login.path("session").path("mustChangePassword").asBoolean());
        String token = login.path("token").asText();
        assertEquals(
                "PASSWORD_CHANGE_REQUIRED",
                json(send("GET", "/api/v1/assets", token, workspace, null), 403)
                        .path("code")
                        .asText());
        assertEquals(200, send("GET", "/api/v1/auth/profile", token, null, null).statusCode());
        assertEquals(
                403,
                send(
                                "PUT",
                                "/api/v1/auth/profile",
                                token,
                                null,
                                Map.of("displayName", "Blocked", "version", 1))
                        .statusCode());
        assertEquals(
                400,
                send(
                                "POST",
                                "/api/v1/auth/password",
                                token,
                                null,
                                Map.of("currentPassword", "incorrect", "newPassword", permanent))
                        .statusCode());
        assertEquals(
                200,
                send(
                                "POST",
                                "/api/v1/auth/password",
                                token,
                                null,
                                Map.of("currentPassword", temporary, "newPassword", permanent))
                        .statusCode());
        assertEquals(401, send("GET", "/api/v1/auth/me", token, null, null).statusCode());
        var fresh = loginAs(user.username(), permanent);
        assertFalse(fresh.path("session").path("mustChangePassword").asBoolean());
        assertEquals(
                200,
                send("GET", "/api/v1/assets", fresh.path("token").asText(), workspace, null)
                        .statusCode());
        assertEquals(
                401,
                send(
                                "POST",
                                "/api/v1/auth/login",
                                null,
                                null,
                                Map.of("username", user.username(), "password", temporary))
                        .statusCode());
    }

    @Test
    void passwordRulesFirstLoginRestrictionAndExplicitRevocationCoverAllTokens() throws Exception {
        var user = identity(true);
        assertTrue(account(user.id()).mustChangePassword());
        assertEquals(
                403,
                send(
                                "POST",
                                "/api/v1/workspaces",
                                user.token(),
                                null,
                                Map.of("name", "Blocked", "slug", "blocked-" + UUID.randomUUID()))
                        .statusCode());
        assertEquals(
                400,
                send(
                                "POST",
                                "/api/v1/auth/password",
                                user.token(),
                                null,
                                Map.of("currentPassword", PASSWORD, "newPassword", PASSWORD))
                        .statusCode());
        assertEquals(
                400,
                send(
                                "POST",
                                "/api/v1/auth/password",
                                user.token(),
                                null,
                                Map.of("currentPassword", PASSWORD, "newPassword", "short"))
                        .statusCode());
        String second = loginAs(user.username(), PASSWORD).path("token").asText();
        assertNotEquals(user.token(), second);
        assertEquals(
                200,
                send("POST", "/api/v1/auth/revoke", user.token(), null, Map.of("version", 0))
                        .statusCode());
        assertEquals(401, send("GET", "/api/v1/auth/me", second, null, null).statusCode());
        assertTrue(
                loginAs(user.username(), PASSWORD)
                        .path("session")
                        .path("mustChangePassword")
                        .asBoolean());
        assertEquals(
                200,
                send(
                                "POST",
                                "/api/v1/users/" + user.id() + "/revoke",
                                admin,
                                null,
                                Map.of("version", 1))
                        .statusCode());
        assertEquals(
                409,
                send(
                                "POST",
                                "/api/v1/users/" + user.id() + "/revoke",
                                admin,
                                null,
                                Map.of("version", 1))
                        .statusCode());
    }

    @Test
    void accountSecurityChangesAndAuditRollbackTogether() throws Exception {
        var user = identity(false);
        String originalHash = account(user.id()).passwordHash();
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.execute(
                    "CREATE FUNCTION reject_identity_audit() RETURNS trigger AS $$ BEGIN IF"
                        + " NEW.action IN ('ACCOUNT_UPDATED','ACCOUNT_PASSWORD_RESET') THEN RAISE"
                        + " EXCEPTION 'identity audit fixture'; END IF; RETURN NEW; END; $$"
                        + " LANGUAGE plpgsql");
            statement.execute(
                    "CREATE TRIGGER reject_identity_audit BEFORE INSERT ON cx_audit FOR EACH ROW"
                            + " EXECUTE FUNCTION reject_identity_audit()");
        }
        try {
            assertEquals(500, manage(admin, user.id(), false, false, 0).statusCode());
            assertEquals(
                    500,
                    send(
                                    "POST",
                                    "/api/v1/users/" + user.id() + "/password",
                                    admin,
                                    null,
                                    Map.of("newPassword", PASSWORD + "-new", "version", 0))
                            .statusCode());
            var current = account(user.id());
            assertTrue(current.enabled());
            assertEquals(0, current.authVersion());
            assertEquals(0, current.version());
            assertEquals(originalHash, current.passwordHash());
            assertEquals(
                    200, send("GET", "/api/v1/auth/me", user.token(), null, null).statusCode());
        } finally {
            try (var connection = database.getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DROP TRIGGER reject_identity_audit ON cx_audit");
                statement.execute("DROP FUNCTION reject_identity_audit()");
            }
        }
        assertEquals(200, manage(admin, user.id(), false, false, 0).statusCode());
        var audit =
                json(send("GET", "/api/v1/users/audit?page=1&size=100", admin, null, null), 200)
                        .toString();
        assertTrue(audit.contains("ACCOUNT_UPDATED"));
        assertFalse(audit.contains(originalHash));
        assertFalse(audit.contains(PASSWORD));
    }

    @Test
    void lastAdministratorAndSelfDowngradeAreProtected() throws Exception {
        var root = currentAdmin();
        var current = account(root.id());
        assertEquals(409, manage(admin, root.id(), false, false, current.version()).statusCode());
        var other = identity(false);
        assertEquals(200, manage(admin, other.id(), true, true, 0).statusCode());
        try {
            String elevated = loginAs(other.username(), PASSWORD).path("token").asText();
            assertEquals(400, manage(elevated, other.id(), true, false, 1).statusCode());
            assertEquals(
                    400,
                    send(
                                    "POST",
                                    "/api/v1/users/" + other.id() + "/password",
                                    elevated,
                                    null,
                                    Map.of("newPassword", PASSWORD + "-self", "version", 1))
                            .statusCode());
        } finally {
            manage(admin, other.id(), false, false, account(other.id()).version());
        }
        assertTrue(account(root.id()).enabled());
        assertTrue(account(root.id()).administrator());
    }

    @Test
    void simultaneousAdministratorDisablesCannotUseARevokedActor() throws Exception {
        var first = identity(false);
        var second = identity(false);
        manage(admin, first.id(), true, true, 0);
        manage(admin, second.id(), true, true, 0);
        String tokenA = loginAs(first.username(), PASSWORD).path("token").asText(),
                tokenB = loginAs(second.username(), PASSWORD).path("token").asText();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var a =
                    pool.submit(
                            () -> {
                                gate.await();
                                return manage(tokenA, second.id(), false, false, 1).statusCode();
                            });
            var b =
                    pool.submit(
                            () -> {
                                gate.await();
                                return manage(tokenB, first.id(), false, false, 1).statusCode();
                            });
            gate.countDown();
            var statuses = List.of(a.get(), b.get());
            assertEquals(1, statuses.stream().filter(s -> s == 200).count());
            assertTrue(statuses.stream().anyMatch(s -> s == 401 || s == 403));
        } finally {
            manage(admin, first.id(), false, false, account(first.id()).version());
            manage(admin, second.id(), false, false, account(second.id()).version());
        }
    }

    @Test
    void workspaceOwnershipMustBeHandedOffBeforeAccountDisableAndVersionsPreventReplay()
            throws Exception {
        var user = identity(false);
        send("PUT", "/api/v1/members/" + user.id(), admin, workspace, Map.of("role", "EDITOR"));
        var before = json(send("GET", "/api/v1/workspaces/ownership", admin, workspace, null), 200);
        var next =
                json(
                        send(
                                "PUT",
                                "/api/v1/workspaces/ownership",
                                admin,
                                workspace,
                                Map.of(
                                        "targetUserId",
                                        user.id(),
                                        "version",
                                        before.path("version").asText())),
                        200);
        assertEquals(403, send("GET", "/api/v1/members", admin, workspace, null).statusCode());
        assertEquals(
                "WORKSPACE_HANDOFF_REQUIRED",
                json(manage(admin, user.id(), false, false, 0), 409).path("code").asText());
        var back =
                json(
                        send(
                                "PUT",
                                "/api/v1/workspaces/ownership",
                                user.token(),
                                workspace,
                                Map.of(
                                        "targetUserId",
                                        currentAdmin().id(),
                                        "version",
                                        next.path("version").asText())),
                        200);
        assertNotEquals(before.path("version").asText(), back.path("version").asText());
        assertEquals(
                409,
                send(
                                "PUT",
                                "/api/v1/workspaces/ownership",
                                admin,
                                workspace,
                                Map.of(
                                        "targetUserId",
                                        user.id(),
                                        "version",
                                        before.path("version").asText()))
                        .statusCode());
        assertEquals(200, manage(admin, user.id(), false, false, 0).statusCode());
    }

    @Test
    void ownershipTransferRollsBackWhenAuditFails() throws Exception {
        var user = identity(false);
        send("PUT", "/api/v1/members/" + user.id(), admin, workspace, Map.of("role", "EDITOR"));
        var before = json(send("GET", "/api/v1/workspaces/ownership", admin, workspace, null), 200);
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.execute(
                    "CREATE FUNCTION reject_handoff_audit() RETURNS trigger AS $$ BEGIN IF"
                            + " NEW.action='WORKSPACE_OWNERSHIP_TRANSFERRED' THEN RAISE EXCEPTION"
                            + " 'handoff fixture'; END IF; RETURN NEW; END; $$ LANGUAGE plpgsql");
            statement.execute(
                    "CREATE TRIGGER reject_handoff_audit BEFORE INSERT ON cx_audit FOR EACH ROW"
                            + " EXECUTE FUNCTION reject_handoff_audit()");
        }
        try {
            assertEquals(
                    500,
                    send(
                                    "PUT",
                                    "/api/v1/workspaces/ownership",
                                    admin,
                                    workspace,
                                    Map.of(
                                            "targetUserId",
                                            user.id(),
                                            "version",
                                            before.path("version").asText()))
                            .statusCode());
            assertEquals(
                    before,
                    json(send("GET", "/api/v1/workspaces/ownership", admin, workspace, null), 200));
            assertEquals(
                    "EDITOR",
                    Solon.context()
                            .getBean(io.catalogx.core.CatalogRepository.class)
                            .role(workspace, user.id())
                            .orElseThrow()
                            .name());
        } finally {
            try (var connection = database.getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DROP TRIGGER reject_handoff_audit ON cx_audit");
                statement.execute("DROP FUNCTION reject_handoff_audit()");
            }
        }
    }

    @Test
    void credentialChangesFenceAnInFlightScanEvenWhenItsRuntimeNotificationWasMissed()
            throws Exception {
        var identity = identity(false);
        manage(admin, identity.id(), true, true, 0);
        var root = currentAdmin();
        var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        catalog.setMembership(
                workspace, identity.id(), io.catalogx.core.workspace.Workspace.Role.OWNER, root);
        var actor = io.catalogx.core.identity.Actor.from(account(identity.id()));
        var service = Solon.context().getBean(io.catalogx.core.sync.SyncService.class);
        var task =
                service.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "Credential fence",
                        "lake",
                        "cat",
                        "sales",
                        List.of("TABLE"),
                        0,
                        true);
        var source = new SyncSource();
        source.entered = new java.util.concurrent.CountDownLatch(1);
        source.release = new java.util.concurrent.CountDownLatch(1);
        try (var scanner = scanner(source)) {
            String id = scanner.start(actor, workspace, task.id()).id();
            assertTrue(source.entered.await(2, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(
                    200,
                    send(
                                    "POST",
                                    "/api/v1/users/" + identity.id() + "/revoke",
                                    admin,
                                    null,
                                    Map.of("version", 1))
                            .statusCode());
            source.release.countDown();
            assertEquals("CANCELLED", awaitScan(id).state());
            assertEquals(0, syncRepository().changes(workspace, id, 1, 20).total());
        } finally {
            source.release.countDown();
            manage(admin, identity.id(), false, false, account(identity.id()).version());
        }
        assertEquals(0, list(admin, workspace).path("total").asInt());
    }

    @Test
    void concurrentOwnershipTransfersYieldOneOwnerAndRejectDisabledTargets() throws Exception {
        var first = identity(false);
        var second = identity(false);
        send("PUT", "/api/v1/members/" + first.id(), admin, workspace, Map.of("role", "EDITOR"));
        send("PUT", "/api/v1/members/" + second.id(), admin, workspace, Map.of("role", "VIEWER"));
        var ownership =
                json(send("GET", "/api/v1/workspaces/ownership", admin, workspace, null), 200);
        String version = ownership.path("version").asText();
        manage(admin, second.id(), false, false, 0);
        assertEquals(
                400,
                send(
                                "PUT",
                                "/api/v1/workspaces/ownership",
                                admin,
                                workspace,
                                Map.of("targetUserId", second.id(), "version", version))
                        .statusCode());
        manage(admin, second.id(), true, false, 1);
        String secondToken = loginAs(second.username(), PASSWORD).path("token").asText();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var gate = new java.util.concurrent.CountDownLatch(1);
            var a =
                    pool.submit(
                            () -> {
                                gate.await();
                                return send(
                                                "PUT",
                                                "/api/v1/workspaces/ownership",
                                                admin,
                                                workspace,
                                                Map.of(
                                                        "targetUserId",
                                                        first.id(),
                                                        "version",
                                                        version))
                                        .statusCode();
                            });
            var b =
                    pool.submit(
                            () -> {
                                gate.await();
                                return send(
                                                "PUT",
                                                "/api/v1/workspaces/ownership",
                                                admin,
                                                workspace,
                                                Map.of(
                                                        "targetUserId",
                                                        second.id(),
                                                        "version",
                                                        version))
                                        .statusCode();
                            });
            gate.countDown();
            var statuses = List.of(a.get(), b.get());
            assertEquals(1, statuses.stream().filter(s -> s == 200).count());
            assertTrue(statuses.stream().anyMatch(s -> s == 403 || s == 409));
        }
        assertEquals(
                1,
                catalogMembers().stream()
                        .filter(m -> m.role() == io.catalogx.core.workspace.Workspace.Role.OWNER)
                        .count());
        var actual =
                Solon.context()
                        .getBean(io.catalogx.core.CatalogRepository.class)
                        .ownership(workspace);
        String ownerToken = actual.ownerId().equals(first.id()) ? first.token() : secondToken;
        assertEquals(
                200,
                send(
                                "PUT",
                                "/api/v1/workspaces/ownership",
                                ownerToken,
                                workspace,
                                Map.of(
                                        "targetUserId",
                                        currentAdmin().id(),
                                        "version",
                                        actual.version()))
                        .statusCode());
    }

    @Test
    void connectionsEncryptCredentialsFenceVersionsAndDoNotCrossWorkspaces() throws Exception {
        String secret = "Bearer " + UUID.randomUUID();
        var body =
                new java.util.HashMap<String, Object>(
                        Map.of(
                                "name",
                                "隔离目录",
                                "provider",
                                "gravitino",
                                "endpoint",
                                "http://127.0.0.1:8090",
                                "enabled",
                                true,
                                "credential",
                                secret));
        assertEquals(
                403, send("POST", "/api/v1/connections", editor, workspace, body).statusCode());
        var created = json(send("POST", "/api/v1/connections", admin, workspace, body), 201);
        String id = created.path("id").asText();
        assertTrue(created.path("credentialConfigured").asBoolean());
        assertFalse(created.toString().contains(secret));
        var repository =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionRepository.class);
        var stored = repository.find(workspace, id).orElseThrow();
        assertFalse(stored.encryptedCredential().contains(secret));
        assertTrue(stored.encryptedCredential().startsWith("v1."));
        var service = Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        assertEquals(secret, service.credential(stored));
        body.remove("credential");
        body.put("version", 0);
        json(send("PUT", "/api/v1/connections/" + id, admin, workspace, body), 200);
        assertEquals(secret, service.credential(repository.find(workspace, id).orElseThrow()));
        assertEquals(
                409, send("PUT", "/api/v1/connections/" + id, admin, workspace, body).statusCode());
        body.put("version", 1);
        body.put("clearCredential", true);
        var cleared = json(send("PUT", "/api/v1/connections/" + id, admin, workspace, body), 200);
        assertFalse(cleared.path("credentialConfigured").asBoolean());
        assertEquals(2, cleared.path("credentialRevision").asLong());
        String other =
                json(
                                send(
                                        "POST",
                                        "/api/v1/workspaces",
                                        admin,
                                        null,
                                        Map.of("slug", "c-" + UUID.randomUUID(), "name", "别的空间")),
                                201)
                        .path("id")
                        .asText();
        assertEquals(
                404, send("PUT", "/api/v1/connections/" + id, admin, other, body).statusCode());
        body.remove("clearCredential");
        body.remove("version");
        body.put("endpoint", "http://example.invalid:8090");
        assertEquals(400, send("POST", "/api/v1/connections", admin, workspace, body).statusCode());
        assertEquals(
                409,
                send("DELETE", "/api/v1/connections/" + id + "?version=1", admin, workspace, null)
                        .statusCode());
        json(
                send("DELETE", "/api/v1/connections/" + id + "?version=2", admin, workspace, null),
                200);
        assertTrue(repository.find(workspace, id).isEmpty());
    }

    @Test
    void encryptedSecretsAreBoundToConnectionContextAndFailClosedWithoutKey() {
        var box =
                new io.catalogx.infrastructure.security.AesGcmSecretBox(
                        java.util.Base64.getEncoder().encodeToString(new byte[32]));
        String encrypted = box.encrypt("workspace:connection:1", "test-secret");
        assertEquals("test-secret", box.decrypt("workspace:connection:1", encrypted));
        assertThrows(
                io.catalogx.core.DomainException.class,
                () -> box.decrypt("another:connection:1", encrypted));
        assertThrows(
                io.catalogx.core.DomainException.class,
                () -> box.decrypt("workspace:connection:1", encrypted + "x"));
        assertThrows(
                io.catalogx.core.DomainException.class,
                () ->
                        new io.catalogx.infrastructure.security.AesGcmSecretBox("")
                                .encrypt("x", "secret"));
    }

    @Test
    void restrictedAssetApprovalRevocationSearchAndLineageUseSameAuthorization() throws Exception {
        String asset =
                create(admin, workspace, "restricted", "scope.restricted").path("id").asText();
        String target = create(admin, workspace, "public", "scope.public").path("id").asText();
        var profileBody =
                Map.of(
                        "tags",
                        List.of("confidential"),
                        "status",
                        "CERTIFIED",
                        "restricted",
                        true,
                        "version",
                        0);
        json(
                send("PUT", "/api/v1/assets/" + asset + "/profile", admin, workspace, profileBody),
                200);
        assertEquals(1, list(reader, workspace).path("total").asInt());
        assertEquals(
                403,
                send("GET", "/api/v1/assets/" + asset + "/profile", reader, workspace, null)
                        .statusCode());
        assertEquals(
                403,
                send("GET", "/api/v1/sync/observations/" + asset, reader, workspace, null)
                        .statusCode());
        assertEquals(
                403,
                send(
                                "PUT",
                                "/api/v1/assets/" + asset,
                                editor,
                                workspace,
                                Map.of("name", "leak", "description", "", "version", 0))
                        .statusCode());
        var event =
                Map.of(
                        "eventId",
                        UUID.randomUUID().toString(),
                        "sourceId",
                        asset,
                        "targetId",
                        target,
                        "source",
                        "test-ingestion",
                        "observedAt",
                        java.time.OffsetDateTime.now().withNano(0).toString());
        var edge = json(send("POST", "/api/v1/lineage/events", admin, workspace, event), 201);
        assertEquals(
                edge, json(send("POST", "/api/v1/lineage/events", admin, workspace, event), 201));
        assertEquals(
                0,
                json(
                                send(
                                        "GET",
                                        "/api/v1/assets/" + target + "/lineage",
                                        reader,
                                        workspace,
                                        null),
                                200)
                        .path("total")
                        .asInt());
        var request = Map.of("assetId", asset, "action", "VIEW", "reason", "合规分析");
        var pending =
                json(send("POST", "/api/v1/access/requests", reader, workspace, request), 201);
        assertEquals(
                409,
                send("POST", "/api/v1/access/requests", reader, workspace, request).statusCode());
        String id = pending.path("id").asText();
        var decision =
                Map.of(
                        "approved",
                        true,
                        "decision",
                        "批准一天",
                        "expiresAt",
                        java.time.OffsetDateTime.now().plusDays(1).toString(),
                        "version",
                        0);
        assertEquals(
                403,
                send(
                                "POST",
                                "/api/v1/access/requests/" + id + "/decision",
                                editor,
                                workspace,
                                decision)
                        .statusCode());
        json(
                send(
                        "POST",
                        "/api/v1/access/requests/" + id + "/decision",
                        admin,
                        workspace,
                        decision),
                200);
        assertEquals(
                409,
                send(
                                "POST",
                                "/api/v1/access/requests/" + id + "/decision",
                                admin,
                                workspace,
                                decision)
                        .statusCode());
        assertEquals(2, list(reader, workspace).path("total").asInt());
        assertEquals(
                1,
                json(
                                send(
                                        "GET",
                                        "/api/v1/assets/" + target + "/lineage",
                                        reader,
                                        workspace,
                                        null),
                                200)
                        .path("total")
                        .asInt());
        assertEquals(
                1,
                json(
                                send(
                                        "GET",
                                        "/api/v1/assets?search=confidential",
                                        reader,
                                        workspace,
                                        null),
                                200)
                        .path("total")
                        .asInt());
        var grant =
                json(send("GET", "/api/v1/access/grants", reader, workspace, null), 200)
                        .path("items")
                        .get(0);
        json(
                send(
                        "POST",
                        "/api/v1/access/grants/" + grant.path("id").asText() + "/revoke?version=0",
                        admin,
                        workspace,
                        null),
                200);
        assertEquals(1, list(reader, workspace).path("total").asInt());
        assertEquals(
                0,
                json(
                                send(
                                        "GET",
                                        "/api/v1/assets/" + target + "/lineage",
                                        reader,
                                        workspace,
                                        null),
                                200)
                        .path("total")
                        .asInt());
        assertEquals(
                0,
                json(
                                send(
                                        "GET",
                                        "/api/v1/assets?search=confidential",
                                        reader,
                                        workspace,
                                        null),
                                200)
                        .path("total")
                        .asInt());
    }

    @Test
    void sharedAnalysisNeverPublishesPrivateHistoryOrOtherUsersResults() throws Exception {
        var saved =
                json(
                        send(
                                "POST",
                                "/api/v1/analyses/saved",
                                admin,
                                workspace,
                                Map.of(
                                        "name",
                                        "private",
                                        "sql",
                                        "SELECT 'private-history'",
                                        "maxRows",
                                        10)),
                        201);
        String id = saved.path("id").asText();
        String documentPath = "/api/v1/analyses/library/" + id;
        assertEquals(404, send("GET", documentPath, reader, workspace, null).statusCode());
        assertEquals(
                "SELECT 'private-history'",
                json(send("GET", documentPath, admin, workspace, null), 200).path("sql").asText());
        assertEquals(
                0,
                json(send("GET", "/api/v1/analyses/library", reader, workspace, null), 200)
                        .path("total")
                        .asInt());
        assertEquals(
                404,
                send("GET", "/api/v1/analyses/library/" + id + "/versions", reader, workspace, null)
                        .statusCode());
        json(
                send(
                        "PUT",
                        "/api/v1/analyses/saved/" + id,
                        admin,
                        workspace,
                        Map.of(
                                "name",
                                "shareable",
                                "sql",
                                "SELECT 'public-sql'",
                                "maxRows",
                                10,
                                "version",
                                0)),
                200);
        var share =
                Map.of(
                        "version",
                        1,
                        "shared",
                        true,
                        "folder",
                        "Revenue",
                        "tags",
                        List.of("weekly"));
        json(
                send("PUT", "/api/v1/analyses/library/" + id + "/sharing", admin, workspace, share),
                200);
        assertEquals(
                "SELECT 'public-sql'",
                json(send("GET", documentPath, reader, workspace, null), 200).path("sql").asText());
        var versions =
                json(
                        send(
                                "GET",
                                "/api/v1/analyses/library/" + id + "/versions",
                                reader,
                                workspace,
                                null),
                        200);
        assertEquals(1, versions.path("total").asInt());
        assertFalse(versions.toString().contains("private-history"));
        assertEquals(
                403,
                send("PUT", "/api/v1/analyses/library/" + id + "/sharing", reader, workspace, share)
                        .statusCode());
        var copy =
                json(
                        send(
                                "POST",
                                "/api/v1/analyses/library/" + id + "/copy",
                                reader,
                                workspace,
                                null),
                        200);
        assertEquals(readerId, copy.path("actorId").asText());
        assertFalse(copy.path("shared").asBoolean());
        assertEquals(
                1,
                json(
                                send(
                                        "GET",
                                        "/api/v1/analyses/library?search=Revenue",
                                        admin,
                                        workspace,
                                        null),
                                200)
                        .path("total")
                        .asInt());
        json(
                send(
                        "PUT",
                        "/api/v1/analyses/library/" + id + "/sharing",
                        admin,
                        workspace,
                        Map.of("version", 2, "shared", false, "folder", "", "tags", List.of())),
                200);
        assertEquals(404, send("GET", documentPath, reader, workspace, null).statusCode());
        assertEquals(
                404,
                send("GET", "/api/v1/analyses/library/" + id + "/versions", reader, workspace, null)
                        .statusCode());
        assertEquals(
                1,
                json(send("GET", "/api/v1/analyses/library", reader, workspace, null), 200)
                        .path("total")
                        .asInt());
        assertEquals(
                403,
                send(
                                "POST",
                                "/api/v1/execution/runs",
                                reader,
                                workspace,
                                Map.of("profileId", id, "sql", "SELECT 1", "mode", "PREVIEW"))
                        .statusCode());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"jdbc-postgresql", "jdbc-mysql"})
    void catalogPlanUsesRealHttpMetadataAndValidatesSessionBeforePreview(String sourceProvider)
            throws Exception {
        boolean mysql = sourceProvider.equals("jdbc-mysql");
        var actor = currentAdmin();
        var connections =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        var upstream =
                com.sun.net.httpserver.HttpServer.create(
                        new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        var sourceDocument =
                new java.util.concurrent.atomic.AtomicReference<Map<String, Object>>(
                        Map.of(
                                "code",
                                0,
                                "catalog",
                                Map.of(
                                        "name",
                                        "catalog",
                                        "provider",
                                        sourceProvider,
                                        "properties",
                                        Map.of(
                                                "jdbc-url",
                                                mysql
                                                        ? "jdbc:mysql://127.0.0.1:3306/sales"
                                                        : "jdbc:postgresql://127.0.0.1:5432/warehouse",
                                                "jdbc-driver",
                                                mysql
                                                        ? "com.mysql.cj.jdbc.Driver"
                                                        : "org.postgresql.Driver",
                                                "jdbc-user",
                                                "reader",
                                                "jdbc-password",
                                                "must-never-enter-plan"))));
        upstream.createContext(
                "/api/metalakes/lake/catalogs/catalog",
                exchange -> {
                    byte[] bytes = JSON.writeValueAsBytes(sourceDocument.get());
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(bytes);
                    }
                });
        upstream.createContext(
                "/api/metalakes/lake/catalogs/catalog/schemas/sales/views/revenue",
                exchange -> {
                    byte[] bytes =
                            JSON.writeValueAsBytes(
                                    Map.of(
                                            "code",
                                            0,
                                            "view",
                                            Map.of(
                                                    "name", "revenue",
                                                    "columns",
                                                            List.of(
                                                                    Map.of(
                                                                            "name", "amount",
                                                                            "type", "long")),
                                                    "representations",
                                                            List.of(Map.of("sql", "SELECT 1")),
                                                    "properties",
                                                            Map.of(
                                                                    "password",
                                                                    "must-never-enter-profile"))));
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, bytes.length);
                    try (var output = exchange.getResponseBody()) {
                        output.write(bytes);
                    }
                });
        upstream.start();
        try {
            var source =
                    connections.save(
                            actor,
                            workspace,
                            null,
                            null,
                            "plan-source",
                            "gravitino",
                            "http://127.0.0.1:" + upstream.getAddress().getPort(),
                            "",
                            "lake",
                            "catalog",
                            true,
                            null,
                            false);
            var query =
                    connections.save(
                            actor,
                            workspace,
                            null,
                            null,
                            "plan-query",
                            "swanlake",
                            "grpc://127.0.0.1:4214",
                            "",
                            "",
                            "",
                            true,
                            null,
                            false);
            String registerPath = "/api/v1/connections/" + source.id() + "/register";
            var viewInput = Map.of("schema", "sales", "name", "revenue", "kind", "VIEW");
            assertEquals(
                    403, send("POST", registerPath, reader, workspace, viewInput).statusCode());
            var view = json(send("POST", registerPath, admin, workspace, viewInput), 201);
            assertEquals("VIEW", view.path("kind").asText());
            assertEquals("view:lake.catalog.sales.revenue", view.path("qualifiedName").asText());
            var viewProfile =
                    json(
                            send(
                                    "GET",
                                    "/api/v1/assets/" + view.path("id").asText() + "/profile",
                                    reader,
                                    workspace,
                                    null),
                            200);
            assertEquals(
                    "amount",
                    viewProfile.path("metadata").path("columns").path(0).path("name").asText());
            assertFalse(viewProfile.toString().contains("must-never-enter-profile"));
            assertFalse(viewProfile.path("metadata").has("representations"));
            var allowedRequest =
                    Map.of(
                            "operationId",
                            "loadCatalog",
                            "path",
                            Map.of("metalake", "lake", "catalog", "catalog"));
            var projected =
                    json(
                            send(
                                    "POST",
                                    "/api/v1/connections/" + source.id() + "/metadata",
                                    admin,
                                    workspace,
                                    allowedRequest),
                            200);
            assertFalse(projected.toString().contains("must-never-enter-plan"));
            assertEquals(
                    403,
                    send(
                                    "POST",
                                    "/api/v1/connections/" + source.id() + "/metadata",
                                    admin,
                                    workspace,
                                    Map.of(
                                            "operationId",
                                            "loadCatalog",
                                            "path",
                                            Map.of("metalake", "lake", "catalog", "outside")))
                            .statusCode());
            assertEquals(
                    403,
                    send(
                                    "POST",
                                    "/api/v1/connections/" + source.id() + "/metadata",
                                    reader,
                                    workspace,
                                    allowedRequest)
                            .statusCode());
            var global =
                    connections.save(
                            actor,
                            workspace,
                            null,
                            null,
                            "global-source",
                            "gravitino",
                            source.endpoint(),
                            "",
                            "*",
                            "*",
                            true,
                            null,
                            false);
            assertEquals(
                    200,
                    send(
                                    "POST",
                                    "/api/v1/connections/" + global.id() + "/metadata",
                                    admin,
                                    workspace,
                                    allowedRequest)
                            .statusCode());
            var disabledOperation =
                    Solon.context()
                            .getBean(io.catalogx.core.assets.MetadataService.class)
                            .manifest(actor)
                            .operations()
                            .stream()
                            .filter(operation -> !operation.available())
                            .findFirst()
                            .orElseThrow();
            assertEquals(
                    403,
                    send(
                                    "POST",
                                    "/api/v1/connections/" + global.id() + "/metadata",
                                    admin,
                                    workspace,
                                    Map.of("operationId", disabledOperation.id()))
                            .statusCode());
            var secured =
                    new io.catalogx.core.connections.ConnectionService(
                            Solon.context()
                                    .getBean(
                                            io.catalogx.core.connections.ConnectionRepository
                                                    .class),
                            Solon.context().getBean(io.catalogx.core.connections.SecretBox.class),
                            Solon.context().getBean(io.catalogx.core.access.AccessService.class),
                            Solon.context().getBean(io.catalogx.spi.ProviderRegistry.class),
                            "127.0.0.1",
                            true);
            var revokedHost =
                    new io.catalogx.core.connections.ConnectionService(
                            Solon.context()
                                    .getBean(
                                            io.catalogx.core.connections.ConnectionRepository
                                                    .class),
                            Solon.context().getBean(io.catalogx.core.connections.SecretBox.class),
                            Solon.context().getBean(io.catalogx.core.access.AccessService.class),
                            Solon.context().getBean(io.catalogx.spi.ProviderRegistry.class),
                            "approved-source.invalid",
                            false);
            assertEquals(
                    400,
                    assertThrows(
                                    io.catalogx.core.DomainException.class,
                                    () -> revokedHost.stored(actor, workspace, source.id()))
                            .status());
            assertEquals(
                    400,
                    assertThrows(
                                    io.catalogx.core.DomainException.class,
                                    () -> secured.stored(actor, workspace, source.id()))
                            .status());
            assertThrows(
                    io.catalogx.core.DomainException.class,
                    () ->
                            connections.save(
                                    actor,
                                    workspace,
                                    null,
                                    null,
                                    "invalid-range",
                                    "gravitino",
                                    source.endpoint(),
                                    "",
                                    "*",
                                    "catalog",
                                    true,
                                    null,
                                    false));
            var registry = new io.catalogx.server.runtime.DefaultProviderRegistry();
            registry.registerFactory(
                    Solon.context()
                            .getBean(io.catalogx.spi.ProviderRegistry.class)
                            .factory("gravitino")
                            .orElseThrow());
            var fail = new java.util.concurrent.atomic.AtomicBoolean(true);
            var scopes = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
            var closed = new java.util.concurrent.atomic.AtomicInteger();
            registry.registerFactory(
                    new io.catalogx.spi.ProviderFactory() {
                        public String type() {
                            return "swanlake";
                        }

                        public io.catalogx.spi.Provider open(Settings settings) {
                            return new io.catalogx.spi.QueryProvider() {
                                public io.catalogx.spi.ProviderDescriptor descriptor() {
                                    return new io.catalogx.spi.ProviderDescriptor(
                                            "swanlake",
                                            "fixture",
                                            io.catalogx.spi.ProviderDescriptor.Kind.QUERY_ENGINE,
                                            java.util.Set.of(
                                                    io.catalogx.spi.ProviderDescriptor.Capability
                                                            .SQL_STREAMING),
                                            true);
                                }

                                public io.catalogx.spi.ProviderHealth probe() {
                                    return new io.catalogx.spi.ProviderHealth(
                                            io.catalogx.spi.ProviderHealth.State.AVAILABLE,
                                            "fixture",
                                            java.time.Instant.now());
                                }

                                public QueryResult execute(
                                        String sql,
                                        int rows,
                                        Duration timeout,
                                        io.catalogx.spi.QueryCancellation cancellation) {
                                    throw new UnsupportedOperationException();
                                }

                                public StreamSummary stream(
                                        String scope,
                                        StreamRequest request,
                                        io.catalogx.spi.QueryCancellation cancellation,
                                        BatchConsumer consumer) {
                                    assertTrue(scopes.add(scope));
                                    assertEquals(1, request.initialization().size());
                                    assertTrue(
                                            request.initialization().get(0).contains("READ_ONLY"));
                                    assertFalse(
                                            request.initialization()
                                                    .get(0)
                                                    .contains("must-never-enter-plan"));
                                    if (fail.get())
                                        throw new io.catalogx.spi.ProviderException("synthetic");
                                    consumer.columns(List.of(new Column("table_name", "Utf8")));
                                    return new StreamSummary(0, 512, false);
                                }

                                public void closeScope(String scope) {
                                    closed.incrementAndGet();
                                }
                            };
                        }
                    });
            try (var runtime =
                    new io.catalogx.server.runtime.ConnectionRuntime(connections, registry)) {
                var repository =
                        Solon.context()
                                .getBean(io.catalogx.core.execution.ExecutionRepository.class);
                var access = Solon.context().getBean(io.catalogx.core.access.AccessService.class);
                var profiles =
                        new io.catalogx.server.runtime.ExecutionProfiles(
                                repository, access, connections, runtime, "127.0.0.1", true);
                var input = new java.util.HashMap<String, Object>();
                input.put("name", "readonly");
                input.put("catalogConnectionId", source.id());
                input.put("queryConnectionId", query.id());
                input.put("metalake", "lake");
                input.put("catalog", "catalog");
                input.put("queryCatalog", "lake_alias");
                input.put("sourceSchema", mysql ? "" : "sales");
                assertEquals(
                        400,
                        send("POST", "/api/v1/execution/profiles", admin, workspace, input)
                                .statusCode());
                if (mysql) input.put("sourceSchema", "sales");
                else input.remove("sourceSchema");
                var created =
                        json(
                                send("POST", "/api/v1/execution/profiles", admin, workspace, input),
                                201);
                assertEquals(sourceProvider, created.path("sourceProvider").asText());
                assertEquals(mysql ? "sales" : "", created.path("sourceSchema").asText());
                var profile = profiles.profile(actor, workspace, created.path("id").asText());
                assertEquals("DRAFT", profile.state());
                assertEquals(sourceProvider, profile.sourceProvider());
                assertEquals(mysql ? "sales" : "", profile.sourceSchema());
                assertEquals(
                        sourceProvider,
                        profiles.profile(actor, workspace, profile.id()).sourceProvider());
                assertEquals(
                        mysql ? "sales" : "",
                        profiles.profile(actor, workspace, profile.id()).sourceSchema());
                assertFalse(profile.plan().contains("must-never-enter-plan"));
                assertTrue(profile.plan().contains("user=reader"));
                final var original = profile;
                assertThrows(
                        io.catalogx.core.DomainException.class,
                        () -> profiles.apply(actor, workspace, original.id(), original.version()));
                profile = profiles.profile(actor, workspace, profile.id());
                assertEquals("FAILED", profile.state());
                fail.set(false);
                profile = profiles.apply(actor, workspace, profile.id(), profile.version());
                assertEquals("READY", profile.state());
                assertEquals(2, closed.get());
                var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
                var asset =
                        catalog.importTypedExternal(
                                workspace,
                                "order\"table",
                                "lake.catalog.sales.order",
                                "TABLE",
                                "",
                                "gravitino+instance://"
                                        + source.id()
                                        + "/lake/catalog/sales/table/order%22table",
                                actor);
                assertEquals(
                        mysql
                                ? "SELECT * FROM \"lake_alias\".\"order\"\"table\" LIMIT 100"
                                : "SELECT * FROM \"lake_alias\".\"sales\".\"order\"\"table\" LIMIT"
                                        + " 100",
                        profiles.preview(actor, workspace, profile.id(), asset).sql());
                final var ready = profile;
                if (mysql) {
                    var wrongDatabase =
                            catalog.importTypedExternal(
                                    workspace,
                                    "other_db_table",
                                    "lake.catalog.other.orders",
                                    "TABLE",
                                    "",
                                    "gravitino+instance://"
                                            + source.id()
                                            + "/lake/catalog/other/table/orders",
                                    actor);
                    assertThrows(
                            io.catalogx.core.DomainException.class,
                            () -> profiles.preview(actor, workspace, ready.id(), wrongDatabase));
                }

                var foreign =
                        catalog.importTypedExternal(
                                workspace,
                                "other",
                                "other.catalog.table",
                                "TABLE",
                                "",
                                "gravitino+instance://" + source.id() + "/lake/other/sales/table/t",
                                actor);
                var completions =
                        json(
                                send(
                                        "GET",
                                        "/api/v1/analyses/completions?profileId=" + profile.id(),
                                        admin,
                                        workspace,
                                        null),
                                200);
                assertTrue(completions.isArray());
                var names = new java.util.ArrayList<String>();
                completions.forEach(value -> names.add(value.path("table").asText()));
                assertEquals(
                        List.of(
                                mysql
                                        ? "lake_alias.order\"table"
                                        : "lake_alias.sales.order\"table"),
                        names);
                assertThrows(
                        io.catalogx.core.DomainException.class,
                        () -> profiles.preview(actor, workspace, ready.id(), foreign));
                var disabled =
                        new io.catalogx.server.runtime.ExecutionProfiles(
                                repository, access, connections, runtime, "127.0.0.1", false);
                assertEquals(
                        403,
                        assertThrows(
                                        io.catalogx.core.DomainException.class,
                                        () ->
                                                disabled.apply(
                                                        new io.catalogx.core.identity.Actor(
                                                                readerId, "reader", false),
                                                        workspace,
                                                        ready.id(),
                                                        ready.version()))
                                .status());
                sourceDocument.set(
                        Map.of(
                                "code",
                                0,
                                "catalog",
                                Map.of("provider", "hive", "properties", Map.of())));
                assertThrows(
                        io.catalogx.core.DomainException.class,
                        () ->
                                profiles.create(
                                        actor,
                                        workspace,
                                        "unsupported",
                                        source.id(),
                                        query.id(),
                                        "lake",
                                        "catalog",
                                        "unsupported"));
            }
        } finally {
            upstream.stop(0);
        }
    }

    @Test
    void managedArtifactsPersistAndAreFencedByConnectionRotationAndProfileRevocation()
            throws Exception {
        var actor = currentAdmin();
        var connections =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        var source =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "source",
                        "gravitino",
                        "http://127.0.0.1:8090",
                        "",
                        "lake",
                        "catalog",
                        true,
                        null,
                        false);
        var query =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "query",
                        "swanlake",
                        "grpc://127.0.0.1:4214",
                        "",
                        "",
                        "",
                        true,
                        null,
                        false);
        var repository =
                Solon.context().getBean(io.catalogx.core.execution.ExecutionRepository.class);
        var additionalSource =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "additional-source",
                        "gravitino",
                        source.endpoint(),
                        "",
                        "lake",
                        "catalog",
                        true,
                        null,
                        false);
        var p =
                repository.createProfile(
                        new io.catalogx.core.execution.ExecutionRepository.Profile(
                                UUID.randomUUID().toString(),
                                workspace,
                                "test-mount",
                                source.id(),
                                query.id(),
                                "lake",
                                "catalog",
                                "demo",
                                "ATTACH 'test' AS demo (TYPE postgres, READ_ONLY)",
                                "DRAFT",
                                "",
                                0,
                                0,
                                0,
                                false),
                        actor);
        p =
                repository.transitionProfile(
                        workspace,
                        p.id(),
                        actor,
                        p.version(),
                        "DRAFT",
                        "READY",
                        "protocol fixture");
        var additionalProfile =
                repository.createProfile(
                        new io.catalogx.core.execution.ExecutionRepository.Profile(
                                UUID.randomUUID().toString(),
                                workspace,
                                "additional-mount",
                                additionalSource.id(),
                                query.id(),
                                "lake",
                                "catalog",
                                "extra",
                                "ATTACH 'test' AS extra (TYPE postgres, READ_ONLY)",
                                "DRAFT",
                                "",
                                0,
                                0,
                                0,
                                false),
                        actor);
        repository.transitionProfile(
                workspace,
                additionalProfile.id(),
                actor,
                additionalProfile.version(),
                "DRAFT",
                "READY",
                "protocol fixture");
        var registry = new io.catalogx.server.runtime.DefaultProviderRegistry();
        var initialized = new java.util.concurrent.atomic.AtomicInteger();
        var writtenBatches = new java.util.concurrent.atomic.AtomicInteger();
        var beforeRows = new java.util.concurrent.atomic.AtomicReference<Runnable>(() -> {});
        registry.registerFactory(
                new io.catalogx.spi.ProviderFactory() {
                    public String type() {
                        return "swanlake";
                    }

                    public io.catalogx.spi.Provider open(Settings settings) {
                        return new io.catalogx.spi.QueryProvider() {
                            public io.catalogx.spi.ProviderDescriptor descriptor() {
                                return new io.catalogx.spi.ProviderDescriptor(
                                        "swanlake",
                                        "fixture",
                                        io.catalogx.spi.ProviderDescriptor.Kind.QUERY_ENGINE,
                                        java.util.Set.of(
                                                io.catalogx.spi.ProviderDescriptor.Capability
                                                        .SQL_STREAMING),
                                        true);
                            }

                            public io.catalogx.spi.ProviderHealth probe() {
                                return new io.catalogx.spi.ProviderHealth(
                                        io.catalogx.spi.ProviderHealth.State.AVAILABLE,
                                        "fixture",
                                        java.time.Instant.now());
                            }

                            public QueryResult execute(
                                    String sql,
                                    int rows,
                                    Duration timeout,
                                    io.catalogx.spi.QueryCancellation cancellation) {
                                throw new UnsupportedOperationException();
                            }

                            public StreamSummary stream(
                                    String scope,
                                    StreamRequest request,
                                    io.catalogx.spi.QueryCancellation cancellation,
                                    BatchConsumer consumer) {
                                assertEquals(2, request.initialization().size());
                                assertTrue(request.initialization().get(0).contains("READ_ONLY"));
                                initialized.incrementAndGet();
                                consumer.columns(List.of(new Column("value", "text")));
                                beforeRows.get().run();
                                for (int i = 0; i < 5; i++) {
                                    consumer.rows(List.of(List.of("=1+1")));
                                    writtenBatches.incrementAndGet();
                                }
                                return new StreamSummary(5, 500, false);
                            }
                        };
                    }
                });
        var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        var access = Solon.context().getBean(io.catalogx.core.access.AccessService.class);
        var store = Solon.context().getBean(io.catalogx.core.execution.ResultStore.class);
        try (var runtime =
                new io.catalogx.server.runtime.ConnectionRuntime(connections, registry)) {
            var profiles =
                    new io.catalogx.server.runtime.ExecutionProfiles(
                            repository, access, connections, runtime, "127.0.0.1", true);
            String id;
            try (var managed =
                    new io.catalogx.server.runtime.ManagedQueryService(
                            repository,
                            profiles,
                            catalog,
                            store,
                            io.catalogx.core.execution.ExecutionBudget.defaults())) {
                managed.start();
                var run =
                        managed.submit(
                                actor,
                                workspace,
                                p.id(),
                                "SELECT fixture",
                                "EXPORT",
                                100L,
                                catalog.userById(actor.id()).orElseThrow().authVersion(),
                                List.of(additionalProfile.id()));
                id = run.id();
                for (int i = 0;
                        i < 100
                                && java.util.Set.of("QUEUED", "RUNNING")
                                        .contains(managed.get(actor, workspace, id).state());
                        i++) Thread.sleep(20);
                assertEquals("SUCCEEDED", managed.get(actor, workspace, id).state());
                try (var input = managed.download(actor, workspace, id)) {
                    assertTrue(
                            new String(
                                            input.readAllBytes(),
                                            java.nio.charset.StandardCharsets.UTF_8)
                                    .contains("'=1+1"));
                }
                var response =
                        send(
                                "GET",
                                "/api/v1/execution/runs/" + id + "/download",
                                admin,
                                workspace,
                                null);
                assertEquals(200, response.statusCode(), response.body());
                assertTrue(response.body().contains("'=1+1"));
                assertEquals(
                        response.body().getBytes(java.nio.charset.StandardCharsets.UTF_8).length,
                        response.headers().firstValueAsLong("X-Result-Bytes").orElseThrow());
            }
            try (var managed =
                    new io.catalogx.server.runtime.ManagedQueryService(
                            repository,
                            profiles,
                            catalog,
                            store,
                            io.catalogx.core.execution.ExecutionBudget.defaults())) {
                managed.start();
                assertTrue(managed.readable(actor, workspace, id).resultAvailable());
                assertEquals(1, initialized.get());
                beforeRows.set(
                        () ->
                                connections.save(
                                        actor,
                                        workspace,
                                        additionalSource.id(),
                                        0L,
                                        "additional-source",
                                        "gravitino",
                                        additionalSource.endpoint(),
                                        "",
                                        "lake",
                                        "catalog",
                                        true,
                                        null,
                                        false));
                var interrupted =
                        managed.submit(
                                actor,
                                workspace,
                                p.id(),
                                "SELECT fixture",
                                "PREVIEW",
                                100L,
                                catalog.userById(actor.id()).orElseThrow().authVersion(),
                                List.of(additionalProfile.id()));
                for (int i = 0;
                        i < 100
                                && java.util.Set.of("QUEUED", "RUNNING")
                                        .contains(
                                                managed.get(actor, workspace, interrupted.id())
                                                        .state());
                        i++) Thread.sleep(20);
                assertEquals("FAILED", managed.get(actor, workspace, interrupted.id()).state());
                assertEquals(2, initialized.get());
                assertEquals(
                        5, writtenBatches.get(), "rotated connection must fence the next batch");
                final String resultId = id;
                assertThrows(
                        io.catalogx.core.DomainException.class,
                        () -> managed.download(actor, workspace, resultId));
                profiles.revoke(actor, workspace, p.id(), p.version());
                assertThrows(
                        io.catalogx.core.DomainException.class,
                        () -> managed.readable(actor, workspace, resultId));
            }
        }
    }

    @Test
    void stagedApplyDoesNotBlockConnectionWritesInAnotherWorkspace() throws Exception {
        var actor = currentAdmin();
        var task = syncTask();
        var connections =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        var source =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "source",
                        "gravitino",
                        "http://127.0.0.1:8090",
                        "",
                        task.metalake(),
                        task.catalog(),
                        true,
                        null,
                        false);
        var stage = Solon.context().getBean(io.catalogx.core.sync.StagedSyncRepository.class);
        var settings = stage.settings(workspace, actor, task.id(), source.id(), 2000, 300, 0);
        var run = syncRepository().begin(task, actor);
        var checkpoint = stage.claim(task, run, actor, settings, 0, false);
        stage.inventoried(checkpoint);
        stage.verifyStart(checkpoint);
        stage.complete(checkpoint, actor);
        var other =
                json(
                                send(
                                        "POST",
                                        "/api/v1/workspaces",
                                        admin,
                                        null,
                                        Map.of(
                                                "slug",
                                                "test-" + UUID.randomUUID(),
                                                "name",
                                                "并行工作空间")),
                                201)
                        .path("id")
                        .asText();
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
                var blocker = database.getConnection();
                var observer = database.getConnection()) {
            blocker.setAutoCommit(false);
            int pid;
            try (var statement = blocker.createStatement();
                    var row = statement.executeQuery("SELECT pg_backend_pid()")) {
                assertTrue(row.next());
                pid = row.getInt(1);
            }
            try (var statement =
                    blocker.prepareStatement("SELECT id FROM cx_sync_run WHERE id=? FOR UPDATE")) {
                statement.setString(1, run.id());
                try (var row = statement.executeQuery()) {
                    assertTrue(row.next());
                }
            }
            var applying = pool.submit(() -> stage.apply(workspace, run.id(), actor));
            try (var waiting =
                    observer.prepareStatement(
                            "SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE ? ="
                                + " ANY(pg_blocking_pids(pid)) AND query LIKE '%cx_sync_run%')")) {
                waiting.setInt(1, pid);
                var deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (true) {
                    try (var row = waiting.executeQuery()) {
                        assertTrue(row.next());
                        if (row.getBoolean(1)) break;
                    }
                    assertFalse(applying.isDone(), "staged apply must wait on its run");
                    assertTrue(
                            System.nanoTime() < deadline,
                            "staged apply did not reach its run lock");
                    Thread.sleep(20);
                }
                var otherWrite =
                        pool.submit(
                                () ->
                                        connections.save(
                                                actor,
                                                other,
                                                null,
                                                null,
                                                "other-source",
                                                "gravitino",
                                                "http://127.0.0.1:8090",
                                                "",
                                                task.metalake(),
                                                task.catalog(),
                                                true,
                                                null,
                                                false));
                assertEquals(
                        other,
                        otherWrite.get(3, java.util.concurrent.TimeUnit.SECONDS).workspaceId());
            } finally {
                blocker.rollback();
            }
            assertEquals("APPLIED", applying.get(5, java.util.concurrent.TimeUnit.SECONDS).state());
        }
    }

    @Test
    void stagedScanResumesWithNewFenceAndAppliesLargeDiffWithoutHeapSnapshot() throws Exception {
        var actor = currentAdmin();
        var task = syncTask();
        var connections =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        var connection =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "large-source",
                        "gravitino",
                        "http://127.0.0.1:8090",
                        "",
                        task.metalake(),
                        task.catalog(),
                        true,
                        null,
                        false);
        var stage = Solon.context().getBean(io.catalogx.core.sync.StagedSyncRepository.class);
        var settings = stage.settings(workspace, actor, task.id(), connection.id(), 2000, 300, 0);
        var run = syncRepository().begin(task, actor);
        var checkpoint = stage.claim(task, run, actor, settings, 0, false);
        for (int offset = 0; offset < 1200; offset += 100) {
            var names =
                    new java.util.ArrayList<
                            io.catalogx.core.sync.StagedSyncRepository.Identifier>();
            for (int i = offset; i < offset + 100; i++)
                names.add(
                        new io.catalogx.core.sync.StagedSyncRepository.Identifier(
                                "TABLE", "table_" + i));
            stage.inventory(checkpoint, names);
        }
        assertEquals(1200, stage.progress(workspace, run.id()).discovered());
        stage.inventoried(checkpoint);
        var picked = stage.pending(checkpoint, 2);
        var first =
                new io.catalogx.core.sync.StagedSyncRepository.Detail(
                        picked.getFirst(), stagedObject(task, connection.id(), picked.getFirst()));
        assertThrows(
                io.catalogx.core.DomainException.class,
                () -> stage.details(checkpoint, List.of(first, first)));
        assertEquals(0, stage.progress(workspace, run.id()).processed());
        stage.details(
                checkpoint,
                picked.stream()
                        .map(
                                name ->
                                        new io.catalogx.core.sync.StagedSyncRepository.Detail(
                                                name, stagedObject(task, connection.id(), name)))
                        .toList());
        assertEquals(2, stage.progress(workspace, run.id()).processed());
        try (var sql = database.getConnection();
                var statement =
                        sql.prepareStatement(
                                "UPDATE cx_sync_run SET lease_until=now()-interval '1 second' WHERE"
                                        + " workspace_id=? AND id=?")) {
            statement.setString(1, workspace);
            statement.setString(2, run.id());
            statement.executeUpdate();
        }
        syncRepository().expire(java.time.Instant.now());
        var replacement =
                stage.claim(
                        task,
                        syncRepository().run(workspace, run.id()).orElseThrow(),
                        actor,
                        settings,
                        0,
                        true);
        assertNotEquals(checkpoint.executor(), replacement.executor());
        assertThrows(io.catalogx.core.DomainException.class, () -> stage.heartbeat(checkpoint));
        assertEquals(2, stage.progress(workspace, run.id()).processed());
        while (true) {
            var pending = stage.pending(replacement, 100);
            if (pending.isEmpty()) break;
            stage.details(
                    replacement,
                    pending.stream()
                            .map(
                                    name ->
                                            new io.catalogx.core.sync.StagedSyncRepository.Detail(
                                                    name,
                                                    stagedObject(task, connection.id(), name)))
                            .toList());
        }
        stage.verifyStart(replacement);
        assertThrows(
                io.catalogx.core.DomainException.class, () -> stage.complete(replacement, actor));
        for (int offset = 0; offset < 1200; offset += 100) {
            var names =
                    new java.util.ArrayList<
                            io.catalogx.core.sync.StagedSyncRepository.Identifier>();
            for (int i = offset; i < offset + 100; i++)
                names.add(
                        new io.catalogx.core.sync.StagedSyncRepository.Identifier(
                                "TABLE", "table_" + i));
            stage.verify(replacement, names);
        }
        stage.complete(replacement, actor);
        assertEquals(1200, syncRepository().run(workspace, run.id()).orElseThrow().newCount());
        stage.apply(workspace, run.id(), actor);
        assertEquals(1200, list(admin, workspace).path("total").asInt());
        var catalog = Solon.context().getBean(io.catalogx.core.CatalogRepository.class);
        var asset = catalog.assets(workspace, "table_0", 1, 20).items().get(0);
        catalog.updateAsset(workspace, asset.id(), asset.version(), asset.name(), "保留业务描述", actor);
        var empty = syncRepository().begin(task, actor);
        var emptyCheckpoint = stage.claim(task, empty, actor, settings, 0, false);
        stage.inventoried(emptyCheckpoint);
        stage.verifyStart(emptyCheckpoint);
        stage.complete(emptyCheckpoint, actor);
        assertEquals(
                1200, syncRepository().run(workspace, empty.id()).orElseThrow().missingCount());
        stage.apply(workspace, empty.id(), actor);
        assertEquals(1200, catalog.assets(workspace, "", 1, 20).total());
        assertEquals("保留业务描述", catalog.asset(workspace, asset.id()).orElseThrow().description());
        assertEquals(
                "MISSING",
                syncRepository().observation(workspace, asset.id()).orElseThrow().state());
    }

    private static io.catalogx.core.sync.SyncRepository.External stagedObject(
            io.catalogx.core.sync.SyncRepository.Task task,
            String connection,
            io.catalogx.core.sync.StagedSyncRepository.Identifier name) {
        return new io.catalogx.core.sync.SyncRepository.External(
                "gravitino+instance://"
                        + connection
                        + "/"
                        + task.metalake()
                        + "/"
                        + task.catalog()
                        + "/"
                        + task.schema()
                        + "/table/"
                        + name.name(),
                task.metalake() + "." + task.catalog() + "." + task.schema() + "." + name.name(),
                name.name(),
                name.kind(),
                "source");
    }

    @Test
    @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(
            named = "CATALOGX_PG_CLIENT_DIR",
            matches = ".+")
    void backupChecksumAndRestoreIntoFreshDatabasePreserveSchemaAndEncryptedCredentials(
            @org.junit.jupiter.api.io.TempDir Path directory) throws Exception {
        var actor = currentAdmin();
        String secret = "Bearer " + UUID.randomUUID();
        var connections =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        var connection =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "backup-source",
                        "gravitino",
                        "http://127.0.0.1:8090",
                        "",
                        "lake",
                        "catalog",
                        true,
                        secret,
                        false);
        Path project = Path.of("").toAbsolutePath();
        while (project != null && !Files.exists(project.resolve("tools/admin.py")))
            project = project.getParent();
        assertNotNull(project);
        Path clients = Path.of(System.getenv("CATALOGX_PG_CLIENT_DIR"));
        String suffix =
                System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win")
                        ? ".exe"
                        : "";
        var env = new java.util.HashMap<String, String>();
        env.put(
                "CATALOGX_DATABASE_URL",
                "jdbc:postgresql://127.0.0.1:" + postgres.getPort() + "/postgres");
        env.put("CATALOGX_DATABASE_USERNAME", "postgres");
        env.put("CATALOGX_DATABASE_PASSWORD", "postgres");
        Path archive = directory.resolve("backup.zip");
        String python = System.getenv().getOrDefault("CATALOGX_TEST_PYTHON", "python");
        String tool = project.resolve("tools/admin.py").toString();
        var backup =
                tool(
                        python,
                        tool,
                        env,
                        "backup",
                        archive.toString(),
                        "--pg-dump",
                        clients.resolve("pg_dump" + suffix).toString());
        assertEquals(0, backup.exit(), backup.output());
        String sha = JSON.readTree(backup.output()).path("sha256").asText();
        assertEquals(64, sha.length());
        assertEquals(
                0,
                tool(python, tool, env, "verify", archive.toString(), "--expected-sha256", sha)
                        .exit());
        String target =
                "catalogx_restore_"
                        + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String[] restore = {
            "restore",
            archive.toString(),
            "--database",
            target,
            "--create-database",
            "--expected-sha256",
            sha,
            "--pg-restore",
            clients.resolve("pg_restore" + suffix).toString(),
            "--createdb",
            clients.resolve("createdb" + suffix).toString(),
            "--psql",
            clients.resolve("psql" + suffix).toString()
        };
        var restored = tool(python, tool, env, restore);
        assertEquals(0, restored.exit(), restored.output());
        try (var restoredDatabase = postgres.getDatabase("postgres", target).getConnection();
                var statement =
                        restoredDatabase.prepareStatement(
                                "SELECT encrypted_credential,credential_revision FROM cx_connection"
                                        + " WHERE workspace_id=? AND id=?")) {
            statement.setString(1, workspace);
            statement.setString(2, connection.id());
            try (var row = statement.executeQuery()) {
                assertTrue(row.next());
                var box = Solon.context().getBean(io.catalogx.core.connections.SecretBox.class);
                assertEquals(
                        secret,
                        box.decrypt(
                                workspace + ":" + connection.id() + ":" + row.getLong(2),
                                row.getString(1)));
            }
        }
        var overwrite =
                java.util.Arrays.stream(restore)
                        .filter(value -> !value.equals("--create-database"))
                        .toArray(String[]::new);
        assertEquals(1, tool(python, tool, env, overwrite).exit());
        Path corrupt = directory.resolve("corrupt.zip");
        Files.copy(archive, corrupt);
        try (var file = new java.io.RandomAccessFile(corrupt.toFile(), "rw")) {
            long position = file.length() / 2;
            file.seek(position);
            int value = file.read();
            file.seek(position);
            file.write(value ^ 1);
        }
        assertEquals(
                1,
                tool(python, tool, env, "verify", corrupt.toString(), "--expected-sha256", sha)
                        .exit());
    }

    private record ToolResult(int exit, String output) {}

    private static ToolResult tool(
            String python, String script, Map<String, String> environment, String... arguments)
            throws Exception {
        var command = new java.util.ArrayList<>(List.of(python, "-X", "utf8", script));
        command.addAll(List.of(arguments));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(environment);
        var process = builder.start();
        assertTrue(
                process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS),
                "Backup tool exceeded test budget");
        return new ToolResult(
                process.exitValue(),
                new String(
                        process.getInputStream().readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    void stagedQuotaAndRetentionAuditAreTransactional() throws Exception {
        var actor = currentAdmin();
        var task = syncTask();
        var connections =
                Solon.context().getBean(io.catalogx.core.connections.ConnectionService.class);
        var connection =
                connections.save(
                        actor,
                        workspace,
                        null,
                        null,
                        "quota",
                        "gravitino",
                        "http://127.0.0.1:8090",
                        "",
                        task.metalake(),
                        task.catalog(),
                        true,
                        null,
                        false);
        var stage = Solon.context().getBean(io.catalogx.core.sync.StagedSyncRepository.class);
        var settings = stage.settings(workspace, actor, task.id(), connection.id(), 2000, 300, 0);
        var run = syncRepository().begin(task, actor);
        var checkpoint = stage.claim(task, run, actor, settings, 0, false);
        var name = new io.catalogx.core.sync.StagedSyncRepository.Identifier("TABLE", "only_once");
        stage.inventory(checkpoint, List.of(name));
        assertEquals(1, stagedCount());
        assertThrows(
                io.catalogx.core.DomainException.class,
                () -> stage.inventory(checkpoint, List.of(name)));
        assertEquals(1, stagedCount());
        assertEquals(1, stage.progress(workspace, run.id()).discovered());
        syncRepository().finish(workspace, run.id(), actor, "FAILED", "synthetic");
        try (var sql = database.getConnection();
                var statement =
                        sql.prepareStatement(
                                "UPDATE cx_sync_run SET finished_at=now()-interval '40 days' WHERE"
                                        + " id=?")) {
            statement.setString(1, run.id());
            statement.executeUpdate();
        }
        var lifecycle =
                Solon.context().getBean(io.catalogx.core.operations.LifecycleRepository.class);
        try (var sql = database.getConnection();
                var statement = sql.createStatement()) {
            statement.execute(
                    "CREATE FUNCTION reject_retention_audit() RETURNS trigger AS $$ BEGIN IF"
                            + " NEW.action='LIFECYCLE_PRUNED' THEN RAISE EXCEPTION 'synthetic audit"
                            + " failure'; END IF; RETURN NEW; END $$ LANGUAGE plpgsql");
            statement.execute(
                    "CREATE TRIGGER reject_retention_audit BEFORE INSERT ON cx_audit FOR EACH ROW"
                            + " EXECUTE FUNCTION reject_retention_audit()");
        }
        try {
            assertThrows(RuntimeException.class, () -> lifecycle.prune(30, 365, 100));
            assertEquals(1, stagedCount());
            assertTrue(syncRepository().run(workspace, run.id()).isPresent());
        } finally {
            try (var sql = database.getConnection();
                    var statement = sql.createStatement()) {
                statement.execute("DROP TRIGGER reject_retention_audit ON cx_audit");
                statement.execute("DROP FUNCTION reject_retention_audit()");
            }
        }
        assertTrue(lifecycle.prune(30, 365, 100).syncRuns() > 0);
        assertEquals(0, stagedCount());
        assertTrue(syncRepository().run(workspace, run.id()).isEmpty());
    }

    private long stagedCount() throws Exception {
        try (var sql = database.getConnection();
                var statement =
                        sql.prepareStatement(
                                "SELECT staged_objects FROM cx_workspace WHERE id=?")) {
            statement.setString(1, workspace);
            try (var rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getLong(1);
            }
        }
    }

    @Test
    void operationsAreAdminOnlyAndDiagnosticsOmitSecretsAndPayloads() throws Exception {
        assertEquals(
                403, send("GET", "/api/v1/operations/status", reader, null, null).statusCode());
        var status = json(send("GET", "/api/v1/operations/status", admin, null, null), 200);
        assertTrue(status.path("controlPlaneReady").asBoolean());
        assertTrue(status.path("storage").path("available").asBoolean());
        assertEquals(2, status.path("budgets").path("concurrency").asInt());
        var metrics = send("GET", "/api/v1/operations/metrics", admin, null, null);
        assertEquals(200, metrics.statusCode());
        assertTrue(metrics.body().contains("catalogx_http_requests_total"));
        assertFalse(metrics.body().contains(PASSWORD));
        var response =
                HTTP.send(
                        request("GET", "/api/v1/operations/diagnostics", admin, null, null),
                        HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, response.statusCode());
        try (var zip =
                new java.util.zip.ZipInputStream(
                        new java.io.ByteArrayInputStream(response.body()))) {
            int count = 0;
            for (java.util.zip.ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                String text =
                        new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                assertFalse(text.contains(PASSWORD));
                assertFalse(text.contains("encryptedCredential"));
                assertFalse(text.contains("PGPASSWORD"));
                count++;
            }
            assertEquals(3, count);
        }
    }

    private List<io.catalogx.core.CatalogRepository.Member> catalogMembers() {
        return Solon.context().getBean(io.catalogx.core.CatalogRepository.class).members(workspace);
    }

    @Test
    void openLineageResolvesOnlyRegisteredWorkspaceAssetsAndReplaysIdempotently() throws Exception {
        var input = create(admin, workspace, "Orders", "lake.sales.orders");
        var output = create(admin, workspace, "Revenue", "lake.sales.revenue");
        var event = new java.util.HashMap<String, Object>();
        event.put("eventType", "COMPLETE");
        event.put("eventTime", "2026-01-01T00:00:00.123456789Z");
        event.put("run", Map.of("runId", UUID.randomUUID().toString(), "facets", Map.of()));
        event.put("job", Map.of("namespace", "lake", "name", "regional-revenue"));
        event.put("producer", "https://catalogx.local/test");
        event.put("schemaURL", "https://openlineage.io/spec/2-0-2/OpenLineage.json");
        event.put("inputs", List.of(Map.of("namespace", "lake", "name", "sales.orders")));
        event.put("outputs", List.of(Map.of("namespace", "lake", "name", "sales.revenue")));
        String endpoint = "/api/v1/lineage/openlineage";
        var first = json(send("POST", endpoint, admin, workspace, event), 201);
        assertEquals(1, first.size());
        assertEquals(input.path("id").asText(), first.get(0).path("sourceId").asText());
        assertEquals(output.path("id").asText(), first.get(0).path("targetId").asText());
        assertEquals(first, json(send("POST", endpoint, admin, workspace, event), 201));
        assertEquals(0, first.get(0).path("columns").size());
        var amount = Map.of("namespace", "lake", "name", "sales.orders", "field", "amount");
        var fields = new java.util.HashMap<String, Object>();
        fields.put("Revenue", Map.of("inputFields", List.of(amount, amount)));
        event.put(
                "outputs",
                List.of(
                        Map.of(
                                "namespace",
                                "lake",
                                "name",
                                "sales.revenue",
                                "facets",
                                Map.of("columnLineage", Map.of("fields", fields)))));
        var enriched = json(send("POST", endpoint, admin, workspace, event), 201);
        var columns = enriched.get(0).path("columns");
        assertEquals(first.get(0).path("id"), enriched.get(0).path("id"));
        assertEquals(1, columns.size());
        assertEquals("amount", columns.get(0).path("sourceColumn").asText());
        assertEquals("Revenue", columns.get(0).path("targetColumn").asText());
        assertEquals(enriched, json(send("POST", endpoint, admin, workspace, event), 201));
        fields.put(
                "Revenue",
                Map.of(
                        "inputFields",
                        List.of(
                                Map.of(
                                        "namespace", "lake",
                                        "name", "sales.orders",
                                        "field", "subtotal"))));
        assertEquals(409, send("POST", endpoint, admin, workspace, event).statusCode());
        fields.put(
                "Revenue",
                Map.of(
                        "inputFields",
                        List.of(
                                Map.of(
                                        "namespace", "lake",
                                        "name", "sales.customers",
                                        "field", "amount"))));
        assertEquals(400, send("POST", endpoint, admin, workspace, event).statusCode());
        event.put("outputs", List.of(Map.of("namespace", "lake", "name", "sales.revenue")));
        assertEquals(enriched, json(send("POST", endpoint, admin, workspace, event), 201));
        var stored =
                json(
                        send(
                                "GET",
                                "/api/v1/assets/" + output.path("id").asText() + "/lineage",
                                admin,
                                workspace,
                                null),
                        200);
        assertEquals(1, stored.path("total").asInt());
        assertEquals(columns, stored.path("items").get(0).path("columns"));
        assertEquals(401, send("POST", endpoint, null, workspace, event).statusCode());
        assertEquals(403, send("POST", endpoint, editor, workspace, event).statusCode());
        event.put("outputs", List.of(Map.of("namespace", "other", "name", "unregistered")));
        assertEquals(422, send("POST", endpoint, admin, workspace, event).statusCode());
        event.put("eventType", "START");
        assertEquals(0, json(send("POST", endpoint, admin, workspace, event), 201).size());
        event.put("eventType", "UNKNOWN");
        assertEquals(400, send("POST", endpoint, admin, workspace, event).statusCode());
    }

    @Test
    void openLineageCompletesFlinkRunsUsingDatasetsFromTheirStartEvent() throws Exception {
        var orders = create(admin, workspace, "Orders", "lake.default.orders");
        var revenue = create(admin, workspace, "Revenue", "lake.default.revenue");
        var foreign =
                json(
                                send(
                                        "POST",
                                        "/api/v1/workspaces",
                                        admin,
                                        null,
                                        Map.of("slug", "other-flink", "name", "Other Flink")),
                                201)
                        .path("id")
                        .asText();
        create(admin, foreign, "Orders", "lake.default.orders");
        create(admin, foreign, "Revenue", "lake.default.revenue");
        var run = Map.of("runId", UUID.randomUUID().toString());
        var job = Map.of("namespace", "lake", "name", "regional-revenue");
        var common = new java.util.HashMap<String, Object>();
        common.put("run", run);
        common.put("job", job);
        common.put("producer", "https://catalogx.local/test");
        common.put("schemaURL", "https://openlineage.io/spec/2-0-2/OpenLineage.json");

        var start = new java.util.HashMap<>(common);
        start.put("eventType", "START");
        start.put("eventTime", "2026-09-01T00:00:00Z");
        start.put("inputs", List.of(Map.of("namespace", "lake", "name", "default.orders")));
        start.put(
                "outputs",
                List.of(
                        Map.of(
                                "namespace", "lake",
                                "name", "default.revenue",
                                "facets",
                                        Map.of(
                                                "columnLineage",
                                                Map.of(
                                                        "fields",
                                                        Map.of(
                                                                "revenue",
                                                                Map.of(
                                                                        "inputFields",
                                                                        List.of(
                                                                                Map.of(
                                                                                        "namespace",
                                                                                                "lake",
                                                                                        "name",
                                                                                                "default.orders",
                                                                                        "field",
                                                                                                "amount")))))))));
        var complete = new java.util.HashMap<>(common);
        complete.put("eventType", "COMPLETE");
        complete.put("eventTime", "2026-09-01T00:00:02Z");
        String endpoint = "/api/v1/lineage/openlineage";
        assertEquals(0, json(send("POST", endpoint, admin, workspace, start), 201).size());
        assertEquals(0, json(send("POST", endpoint, admin, foreign, complete), 201).size());
        complete.put("job", Map.of("namespace", "lake", "name", "unrelated-job"));
        assertEquals(0, json(send("POST", endpoint, admin, workspace, complete), 201).size());
        complete.put("job", job);
        var recorded = json(send("POST", endpoint, admin, workspace, complete), 201);
        assertEquals(1, recorded.size());
        assertEquals(orders.path("id"), recorded.get(0).path("sourceId"));
        assertEquals(revenue.path("id"), recorded.get(0).path("targetId"));
        assertEquals(
                "amount", recorded.get(0).path("columns").get(0).path("sourceColumn").asText());
        assertEquals(
                "revenue", recorded.get(0).path("columns").get(0).path("targetColumn").asText());
        assertEquals(recorded, json(send("POST", endpoint, admin, workspace, complete), 201));
    }

    @Test
    void openLineageBatchRollsBackEveryEdgeAndAuditWhenLaterAuditFails() throws Exception {
        create(admin, workspace, "Orders", "lake.sales.orders");
        create(admin, workspace, "Customers", "lake.sales.customers");
        var output = create(admin, workspace, "Revenue", "lake.sales.revenue");
        var event =
                Map.of(
                        "eventType",
                        "COMPLETE",
                        "eventTime",
                        "2026-01-01T00:00:00Z",
                        "run",
                        Map.of("runId", UUID.randomUUID().toString()),
                        "job",
                        Map.of("namespace", "lake", "name", "regional-revenue"),
                        "producer",
                        "https://catalogx.local/test",
                        "schemaURL",
                        "https://openlineage.io/spec/2-0-2/OpenLineage.json",
                        "inputs",
                        List.of(
                                Map.of("namespace", "lake", "name", "sales.orders"),
                                Map.of("namespace", "lake", "name", "sales.customers")),
                        "outputs",
                        List.of(Map.of("namespace", "lake", "name", "sales.revenue")));
        try (var connection = database.getConnection();
                var statement = connection.createStatement()) {
            statement.execute(
                    "CREATE FUNCTION reject_lineage_batch() RETURNS trigger AS $$ BEGIN IF"
                        + " NEW.action='LINEAGE_OBSERVED' AND (SELECT count(*) FROM cx_lineage_edge"
                        + " WHERE workspace_id=NEW.workspace_id)>1 THEN RAISE EXCEPTION 'lineage"
                        + " audit fixture failure'; END IF; RETURN NEW; END $$ LANGUAGE plpgsql");
            statement.execute(
                    "CREATE TRIGGER reject_lineage_batch BEFORE INSERT ON cx_audit FOR EACH ROW"
                            + " EXECUTE FUNCTION reject_lineage_batch()");
        }
        try {
            assertEquals(
                    500,
                    send("POST", "/api/v1/lineage/openlineage", admin, workspace, event)
                            .statusCode());
            var edges =
                    json(
                            send(
                                    "GET",
                                    "/api/v1/assets/" + output.path("id").asText() + "/lineage",
                                    admin,
                                    workspace,
                                    null),
                            200);
            assertEquals(0, edges.path("total").asInt());
        } finally {
            try (var connection = database.getConnection();
                    var statement = connection.createStatement()) {
                statement.execute("DROP TRIGGER reject_lineage_batch ON cx_audit");
                statement.execute("DROP FUNCTION reject_lineage_batch()");
            }
        }
        assertEquals(
                2,
                json(send("POST", "/api/v1/lineage/openlineage", admin, workspace, event), 201)
                        .size());
    }

    private static String login(String username) throws Exception {
        return json(
                        send(
                                "POST",
                                "/api/v1/auth/login",
                                null,
                                null,
                                Map.of("username", username, "password", PASSWORD)),
                        200)
                .path("token")
                .asText();
    }

    private static Map<String, String> assetBody(String name, String qualifiedName) {
        return Map.of(
                "name", name, "qualifiedName", qualifiedName, "kind", "TABLE", "description", "");
    }

    private static JsonNode create(
            String token, String workspace, String name, String qualifiedName) throws Exception {
        return json(
                send("POST", "/api/v1/assets", token, workspace, assetBody(name, qualifiedName)),
                201);
    }

    private static JsonNode list(String token, String workspace) throws Exception {
        return json(send("GET", "/api/v1/assets", token, workspace, null), 200);
    }

    private static JsonNode json(HttpResponse<String> response, int expected) throws Exception {
        assertEquals(expected, response.statusCode(), response.body());
        return JSON.readTree(response.body());
    }

    private static HttpResponse<String> send(
            String method, String path, String token, String workspace, Object body)
            throws Exception {
        return HTTP.send(
                request(method, path, token, workspace, body),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpRequest request(
            String method, String path, String token, String workspace, Object body)
            throws Exception {
        var request =
                HttpRequest.newBuilder(URI.create(base + path))
                        .timeout(Duration.ofSeconds(15))
                        .header("Content-Type", "application/json");
        if (token != null) request.header("Authorization", "Bearer " + token);
        if (workspace != null) request.header("X-Workspace-Id", workspace);
        return request.method(
                        method,
                        body == null
                                ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(
                                        JSON.writeValueAsString(body)))
                .build();
    }
}

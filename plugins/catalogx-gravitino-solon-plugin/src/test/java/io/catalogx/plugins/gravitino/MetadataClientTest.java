package io.catalogx.plugins.gravitino;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;

import io.catalogx.spi.*;

import org.junit.jupiter.api.Test;

import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

class MetadataClientTest {
    @Test
    void mutationsSendJsonWhileAcceptingVersionedGravitinoResponses() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/api/metalakes",
                exchange -> {
                    exchange.getRequestBody().readAllBytes();
                    if (!"application/json"
                                    .equals(exchange.getRequestHeaders().getFirst("Content-Type"))
                            || !exchange.getRequestHeaders()
                                    .getFirst("Accept")
                                    .contains("application/vnd.gravitino.v1+json")) {
                        exchange.sendResponseHeaders(415, -1);
                    } else {
                        byte[] response = "{\"code\":0}".getBytes(StandardCharsets.UTF_8);
                        exchange.getResponseHeaders()
                                .set("Content-Type", "application/vnd.gravitino.v1+json");
                        exchange.sendResponseHeaders(200, response.length);
                        exchange.getResponseBody().write(response);
                    }
                    exchange.close();
                });
        server.start();
        try (var provider =
                new GravitinoProvider("http://127.0.0.1:" + server.getAddress().getPort(), "")) {
            assertEquals(
                    200,
                    provider.invoke(
                                    new MetadataProvider.Request(
                                            "createMetalake",
                                            Map.of(),
                                            Map.of(),
                                            Map.of("name", "lake")))
                            .upstreamStatus());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void standardJsonLineageEndpointsAcceptTheManagementClient() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/api/lineage",
                exchange -> {
                    String accept = exchange.getRequestHeaders().getFirst("Accept");
                    exchange.getRequestBody().readAllBytes();
                    exchange.sendResponseHeaders(
                            accept.contains("application/json") ? 201 : 406, -1);
                    exchange.close();
                });
        server.start();
        try (var provider =
                new GravitinoProvider("http://127.0.0.1:" + server.getAddress().getPort(), "")) {
            var event =
                    Map.of(
                            "eventType",
                            "COMPLETE",
                            "eventTime",
                            "2026-01-01T00:00:00Z",
                            "run",
                            Map.of("runId", java.util.UUID.randomUUID().toString()),
                            "job",
                            Map.of("namespace", "lake", "name", "view-observer"),
                            "producer",
                            "https://catalogx.local/test",
                            "schemaURL",
                            "https://openlineage.io/spec/2-0-2/OpenLineage.json");
            assertEquals(
                    201,
                    provider.invoke(
                                    new MetadataProvider.Request(
                                            "postRunEvent", Map.of(), Map.of(), event))
                            .upstreamStatus());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void pinnedManifestCoversManagementButNeverVendsRawCredentials() {
        try (var provider = new GravitinoProvider("", "")) {
            var manifest = provider.manifest();
            assertEquals("2.0.0-SNAPSHOT", manifest.version());
            assertEquals(157, manifest.operations().size());
            assertEquals(
                    157,
                    manifest.operations().stream()
                            .map(MetadataProvider.Operation::id)
                            .distinct()
                            .count());
            var blocked = manifest.operations().stream().filter(o -> !o.available()).toList();
            assertEquals(2, blocked.size());
            assertTrue(
                    manifest.operations().stream()
                            .anyMatch(o -> o.id().equals("listViews") && o.available()));
            assertTrue(
                    manifest.operations().stream()
                            .anyMatch(o -> o.id().equals("listDomains") && o.available()));
            assertTrue(
                    manifest.operations().stream()
                            .anyMatch(o -> o.id().equals("listSemanticModels") && o.available()));
            for (var operation : blocked)
                assertEquals(
                        403,
                        assertThrows(
                                        ProviderCallException.class,
                                        () ->
                                                provider.invoke(
                                                        new MetadataProvider.Request(
                                                                operation.id(),
                                                                Map.of(),
                                                                Map.of(),
                                                                null)))
                                .status());
            assertThrows(
                    ProviderCallException.class,
                    () ->
                            provider.invoke(
                                    new MetadataProvider.Request(
                                            "arbitraryProxy", Map.of(), Map.of(), null)));
        }
    }

    @Test
    void routesUseDeclaredMethodsContextPathAndAuthenticationAndRedactSecrets() throws Exception {
        var calls = new CopyOnWriteArrayList<String>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/prefix/api/",
                e -> {
                    calls.add(
                            e.getRequestMethod()
                                    + " "
                                    + e.getRequestURI()
                                    + " "
                                    + e.getRequestHeaders().getFirst("Authorization"));
                    e.getRequestBody().readAllBytes();
                    byte[] body =
                            "{\"code\":0,\"large\":9223372036854775807,\"decimal\":0.1234567890123456789,\"properties\":{\"password\":\"fixture-only\",\"endpoint\":\"jdbc:mysql://user:pass@host/db?token=hidden\",\"nested\":[{\"access_key\":\"hidden\"}]}}"
                                    .getBytes(StandardCharsets.UTF_8);
                    e.sendResponseHeaders(200, body.length);
                    e.getResponseBody().write(body);
                    e.close();
                });
        server.start();
        try (var provider =
                new GravitinoProvider(
                        "http://127.0.0.1:" + server.getAddress().getPort() + "/prefix",
                        "Bearer test-only")) {
            var reply =
                    provider.invoke(
                            new MetadataProvider.Request(
                                    "createMetalake", Map.of(), Map.of(), Map.of("name", "lake")));
            assertEquals("9223372036854775807", reply.document().get("large"));
            assertEquals("0.1234567890123456789", reply.document().get("decimal"));
            assertFalse(reply.document().toString().contains("fixture-only"));
            assertFalse(reply.document().toString().contains("user:pass"));
            assertFalse(reply.document().toString().contains("hidden"));
            provider.invoke(
                    new MetadataProvider.Request(
                            "alterMetalake",
                            Map.of("name", "lake"),
                            Map.of(),
                            Map.of(
                                    "updates",
                                    List.of(Map.of("@type", "rename", "newName", "new")))));
            provider.invoke(
                    new MetadataProvider.Request(
                            "listTables",
                            Map.of(
                                    "metalake",
                                    "lake",
                                    "catalog",
                                    "cat",
                                    "schema",
                                    "schema with space"),
                            Map.of(),
                            null));
            provider.invoke(
                    new MetadataProvider.Request(
                            "runJob",
                            Map.of("metalake", "lake"),
                            Map.of(),
                            Map.of("jobTemplateName", "job")));
            assertTrue(calls.get(0).startsWith("POST /prefix/api/metalakes Bearer test-only"));
            assertTrue(calls.get(1).startsWith("PUT /prefix/api/metalakes/lake"));
            assertTrue(calls.get(2).contains("schema%20with%20space/tables"));
            assertTrue(calls.get(3).startsWith("POST /prefix/api/metalakes/lake/jobs/runs"));
            int sent = calls.size();
            for (String path : List.of("../other", "%2fsecret", "bad\\path", "a\nb\nc"))
                assertEquals(
                        400,
                        assertThrows(
                                        ProviderCallException.class,
                                        () ->
                                                provider.invoke(
                                                        new MetadataProvider.Request(
                                                                "loadMetalake",
                                                                Map.of("name", path),
                                                                Map.of(),
                                                                null)))
                                .status());
            assertThrows(
                    ProviderCallException.class,
                    () ->
                            provider.invoke(
                                    new MetadataProvider.Request(
                                            "createMetalake", Map.of(), Map.of(), Map.of())));
            assertThrows(
                    ProviderCallException.class,
                    () ->
                            provider.invoke(
                                    new MetadataProvider.Request(
                                            "listMetalakes",
                                            Map.of(),
                                            Map.of("url", "http://elsewhere"),
                                            null)));
            assertEquals(sent, calls.size(), "Invalid requests must not reach upstream");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void mutationServerFailureIsUncertainButRejectedInputIsNotRetried() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        server.createContext(
                "/",
                e -> {
                    calls.incrementAndGet();
                    e.getRequestBody().readAllBytes();
                    e.sendResponseHeaders(503, -1);
                    e.close();
                });
        server.start();
        try (var provider =
                new GravitinoProvider("http://127.0.0.1:" + server.getAddress().getPort(), "")) {
            assertTrue(
                    assertThrows(
                                    ProviderCallException.class,
                                    () ->
                                            provider.invoke(
                                                    new MetadataProvider.Request(
                                                            "createMetalake",
                                                            Map.of(),
                                                            Map.of(),
                                                            Map.of("name", "lake"))))
                            .uncertain());
            assertFalse(
                    assertThrows(
                                    ProviderCallException.class,
                                    () ->
                                            provider.invoke(
                                                    new MetadataProvider.Request(
                                                            "listMetalakes",
                                                            Map.of(),
                                                            Map.of(),
                                                            null)))
                            .uncertain());
            assertEquals(2, calls.get());
        } finally {
            server.stop(0);
        }
    }
}

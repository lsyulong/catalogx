package io.catalogx.plugins.gravitino;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;

import io.catalogx.spi.ProviderException;
import io.catalogx.spi.ProviderHealth;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

class GravitinoProviderTest {
    @Test
    void inventoryStreamsBeyondPreviewCapAndRejectsIncompleteEnvelope() throws Exception {
        var malformed = new java.util.concurrent.atomic.AtomicBoolean();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    exchange.sendResponseHeaders(200, 0);
                    try (var output = exchange.getResponseBody()) {
                        output.write("{\"identifiers\":[".getBytes(StandardCharsets.UTF_8));
                        for (int i = 0; i < 5000; i++)
                            output.write(
                                    ((i == 0 ? "" : ",")
                                                    + "{\"name\":\"table_"
                                                    + i
                                                    + "\",\"namespace\":[\"lake\",\"catalog\",\"schema\"]}")
                                            .getBytes(StandardCharsets.UTF_8));
                        output.write(
                                (malformed.get() ? "]}" : "],\"code\":0}")
                                        .getBytes(StandardCharsets.UTF_8));
                    } finally {
                        exchange.close();
                    }
                });
        server.start();
        try (var provider =
                new GravitinoProvider("http://127.0.0.1:" + server.getAddress().getPort(), "")) {
            var count = new java.util.concurrent.atomic.AtomicLong();
            assertEquals(
                    5000,
                    provider.identifiers(
                            "lake",
                            "catalog",
                            "schema",
                            "TABLE",
                            6000,
                            java.time.Duration.ofSeconds(5),
                            name -> count.incrementAndGet()));
            assertEquals(5000, count.get());
            malformed.set(true);
            assertThrows(
                    ProviderException.class,
                    () ->
                            provider.identifiers(
                                    "lake",
                                    "catalog",
                                    "schema",
                                    "TABLE",
                                    6000,
                                    java.time.Duration.ofSeconds(5),
                                    name -> {}));
            assertThrows(
                    ProviderException.class,
                    () ->
                            provider.identifiers(
                                    "lake",
                                    "catalog",
                                    "schema",
                                    "TABLE",
                                    1000,
                                    java.time.Duration.ofSeconds(5),
                                    name -> {}));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void oversizedResponsesAreStoppedDuringStreaming() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    byte[] body = new byte[1100000];
                    exchange.sendResponseHeaders(200, body.length);
                    try {
                        exchange.getResponseBody().write(body);
                    } finally {
                        exchange.close();
                    }
                });
        server.start();
        try (var provider =
                new GravitinoProvider("http://127.0.0.1:" + server.getAddress().getPort(), "")) {
            assertThrows(ProviderException.class, () -> provider.listCatalogs("lake"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void aStalledBodyCannotHoldTheRequestAfterHeadersArrive() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    exchange.sendResponseHeaders(200, 2);
                    exchange.getResponseBody().flush();
                    try {
                        Thread.sleep(5000);
                        exchange.getResponseBody().write(new byte[] {123, 125});
                    } catch (InterruptedException error) {
                        Thread.currentThread().interrupt();
                    } finally {
                        exchange.close();
                    }
                });
        server.start();
        try (var provider =
                new GravitinoProvider("http://127.0.0.1:" + server.getAddress().getPort(), "")) {
            assertTimeoutPreemptively(
                    java.time.Duration.ofSeconds(4),
                    () ->
                            assertThrows(
                                    ProviderException.class, () -> provider.listCatalogs("lake")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void discoveryUsesExpectedProtocolAndAuthentication() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var unicodePath = new java.util.concurrent.atomic.AtomicReference<String>();
        server.createContext(
                "/api/metalakes/",
                exchange -> {
                    unicodePath.set(exchange.getRequestURI().getRawPath());
                    byte[] body =
                            "{\"code\":0,\"catalogs\":[{\"name\":\"中文目录\"}]}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.createContext(
                "/api/health/ready",
                exchange -> {
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
        server.createContext(
                "/api/metalakes/lake/catalogs",
                exchange -> {
                    boolean valid =
                            "details=true".equals(exchange.getRequestURI().getQuery())
                                    && "Bearer fixture"
                                            .equals(
                                                    exchange.getRequestHeaders()
                                                            .getFirst("Authorization"));
                    byte[] body =
                            "{\"code\":0,\"catalogs\":[{\"name\":\"sales\"}]}"
                                    .getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(valid ? 200 : 403, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.start();
        try (var provider =
                new GravitinoProvider(
                        "http://127.0.0.1:" + server.getAddress().getPort(), "Bearer fixture")) {
            assertEquals(ProviderHealth.State.AVAILABLE, provider.probe().state());
            assertEquals("sales", provider.listCatalogs("lake").getFirst().name());
            assertEquals("中文目录", provider.listCatalogs("湖").getFirst().name());
            assertTrue(unicodePath.get().contains("%E6%B9%96"));
            assertThrows(ProviderException.class, () -> provider.listCatalogs("../../credentials"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void malformedUpstreamPayloadCannotBecomeSuccessfulDiscovery() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/",
                exchange -> {
                    byte[] body = "{\"code\":0}".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
        server.start();
        try (var provider =
                new GravitinoProvider("http://127.0.0.1:" + server.getAddress().getPort(), "")) {
            assertThrows(ProviderException.class, () -> provider.listCatalogs("lake"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void unconfiguredProviderIsExplicitlyDisabled() {
        try (var provider = new GravitinoProvider("", "")) {
            assertFalse(provider.descriptor().configured());
            assertEquals(ProviderHealth.State.DISABLED, provider.probe().state());
            assertThrows(ProviderException.class, () -> provider.listCatalogs("lake"));
        }
    }
}

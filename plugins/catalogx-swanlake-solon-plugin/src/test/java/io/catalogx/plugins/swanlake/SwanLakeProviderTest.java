package io.catalogx.plugins.swanlake;

import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpServer;

import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderHealth;

import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.Set;

class SwanLakeProviderTest {
    @Test
    void statusProbeDoesNotAdvertiseUntestedSqlExecution() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/healthz",
                exchange -> {
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
        server.start();
        try (var provider =
                new SwanLakeProvider("http://127.0.0.1:" + server.getAddress().getPort())) {
            assertEquals(ProviderHealth.State.AVAILABLE, provider.probe().state());
            assertEquals(
                    Set.of(ProviderDescriptor.Capability.SERVICE_HEALTH),
                    provider.descriptor().capabilities());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void missingConnectionIsDisabled() {
        try (var provider = new SwanLakeProvider("")) {
            assertEquals(ProviderHealth.State.DISABLED, provider.probe().state());
        }
    }
}

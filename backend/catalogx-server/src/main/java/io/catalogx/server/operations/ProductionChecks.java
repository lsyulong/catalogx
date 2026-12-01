package io.catalogx.server.operations;

import org.noear.solon.annotation.*;

import java.util.Base64;

public final class ProductionChecks {
    public void validate(org.noear.solon.core.Props cfg) {
        String environment = cfg.get("catalogx.environment", "development");
        if (!java.util.Set.of("development", "test", "production").contains(environment))
            throw new IllegalArgumentException("Unknown CatalogX environment");
        if (!environment.equals("production")) return;
        io.catalogx.server.security.OidcConfiguration.endpoint(
                cfg.get("catalogx.publicUrl", ""), false);
        try {
            if (Base64.getDecoder().decode(cfg.get("catalogx.secrets.masterKey", "")).length != 32)
                throw new IllegalArgumentException();
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException(
                    "Production requires an injected base64 32-byte credential key");
        }
        String password = cfg.get("catalogx.database.password", "");
        if (password.isBlank())
            throw new IllegalArgumentException("Production requires database credentials");
        boolean privateNetwork = cfg.getBool("catalogx.security.privateNetworkPlaintext", false);
        if (!privateNetwork
                && !cfg.get("catalogx.database.url", "").contains("sslmode=verify-full"))
            throw new IllegalArgumentException(
                    "Production PostgreSQL requires verify-full TLS or an explicitly secured"
                            + " private-network deployment");
        if (!privateNetwork) {
            String flight = cfg.get("catalogx.providers.swanlake.flightUrl", "");
            if (!flight.isBlank() && !flight.startsWith("grpc+tls://"))
                throw new IllegalArgumentException(
                        "Production Flight SQL requires TLS outside an explicitly secured private"
                                + " network");
        }
        if (!privateNetwork)
            for (String property :
                    java.util.List.of(
                            "catalogx.providers.gravitino.url",
                            "catalogx.providers.swanlake.statusUrl")) {
                String value = cfg.get(property, "");
                if (!value.isBlank() && !value.startsWith("https://"))
                    throw new IllegalArgumentException(
                            "Production upstream HTTP endpoints require TLS outside an explicitly"
                                    + " secured private network");
            }
        if (cfg.getBool("catalogx.oidc.allowLoopbackHttp", false))
            throw new IllegalArgumentException("Production cannot enable OIDC test HTTP mode");
    }
}

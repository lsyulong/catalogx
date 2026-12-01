package io.catalogx.server;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.*;
import com.sun.net.httpserver.*;

import io.catalogx.core.*;
import io.catalogx.core.identity.*;
import io.catalogx.infrastructure.persistence.DatabaseConfiguration;
import io.catalogx.server.security.*;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

import org.junit.jupiter.api.*;
import org.noear.solon.Solon;

import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

class EnterpriseLoginIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PASSWORD = UUID.randomUUID() + "Aa1!";
    private static EmbeddedPostgres postgres;
    private static HttpServer provider;
    private static String issuer, base;
    private static RSAKey key;
    private static DatabaseConfiguration database;
    private static final Map<String, Map<String, String>> codes = new ConcurrentHashMap<>();
    private static final AtomicReference<String> scenario = new AtomicReference<>("valid");
    private static final AtomicReference<String> lastIdToken = new AtomicReference<>();

    @BeforeAll
    static void start() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("catalogx-test-key").generate();
        provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        issuer = "http://127.0.0.1:" + provider.getAddress().getPort();
        provider.createContext(
                "/.well-known/openid-configuration",
                exchange ->
                        respond(
                                exchange,
                                Map.of(
                                        "issuer",
                                        issuer,
                                        "authorization_endpoint",
                                        issuer + "/authorize",
                                        "token_endpoint",
                                        issuer + "/token",
                                        "jwks_uri",
                                        issuer + "/jwks",
                                        "response_types_supported",
                                        List.of("code"),
                                        "code_challenge_methods_supported",
                                        List.of("S256"),
                                        "id_token_signing_alg_values_supported",
                                        List.of("RS256"))));
        provider.createContext(
                "/jwks",
                exchange -> respond(exchange, new JWKSet(key.toPublicJWK()).toJSONObject()));
        provider.createContext(
                "/authorize",
                exchange -> {
                    var params = form(exchange.getRequestURI().getRawQuery());
                    String code = UUID.randomUUID().toString();
                    codes.put(code, params);
                    exchange.getResponseHeaders()
                            .add(
                                    "Location",
                                    params.get("redirect_uri")
                                            + "?state="
                                            + encode(params.get("state"))
                                            + "&code="
                                            + encode(code));
                    exchange.sendResponseHeaders(302, -1);
                    exchange.close();
                });
        provider.createContext(
                "/token",
                exchange -> {
                    try {
                        var params =
                                form(
                                        new String(
                                                exchange.getRequestBody().readAllBytes(),
                                                StandardCharsets.UTF_8));
                        var original = codes.remove(params.get("code"));
                        if (original == null
                                || !"catalogx-test".equals(params.get("client_id"))
                                || !base.concat("/api/v1/auth/oidc/callback")
                                        .equals(params.get("redirect_uri"))
                                || !original.get("code_challenge")
                                        .equals(
                                                Base64.getUrlEncoder()
                                                        .withoutPadding()
                                                        .encodeToString(
                                                                MessageDigest.getInstance("SHA-256")
                                                                        .digest(
                                                                                params.get(
                                                                                                "code_verifier")
                                                                                        .getBytes(
                                                                                                StandardCharsets
                                                                                                        .UTF_8))))) {
                            exchange.sendResponseHeaders(400, -1);
                            exchange.close();
                            return;
                        }
                        var claims =
                                new JWTClaimsSet.Builder()
                                        .issuer(issuer)
                                        .audience("catalogx-test")
                                        .subject("corp-user-001")
                                        .issueTime(new Date())
                                        .expirationTime(Date.from(Instant.now().plusSeconds(120)))
                                        .claim("nonce", original.get("nonce"))
                                        .claim("name", "企业用户")
                                        .claim("email", "admin@example.invalid")
                                        .claim("sid", "enterprise-session")
                                        .claim("groups", List.of("finance"));
                        switch (scenario.get()) {
                            case "nonce" -> claims.claim("nonce", "wrong");
                            case "audience" -> claims.audience("other-client");
                            case "issuer" -> claims.issuer("https://other.invalid");
                            case "expired" ->
                                    claims.expirationTime(
                                            Date.from(Instant.now().minusSeconds(120)));
                            default -> {}
                        }
                        var jwt =
                                new SignedJWT(
                                        new JWSHeader.Builder(JWSAlgorithm.RS256)
                                                .keyID(key.getKeyID())
                                                .build(),
                                        claims.build());
                        jwt.sign(new RSASSASigner(key));
                        String token = jwt.serialize();
                        if (scenario.get().equals("signature"))
                            token =
                                    token.substring(0, token.lastIndexOf('.') + 1)
                                            + Base64.getUrlEncoder()
                                                    .withoutPadding()
                                                    .encodeToString(new byte[256]);
                        lastIdToken.set(token);
                        respond(
                                exchange,
                                Map.of(
                                        "id_token",
                                        token,
                                        "access_token",
                                        "unused-test-token",
                                        "token_type",
                                        "Bearer",
                                        "expires_in",
                                        120));
                    } catch (Exception error) {
                        exchange.sendResponseHeaders(500, -1);
                        exchange.close();
                    }
                });
        provider.start();
        postgres = EmbeddedPostgres.builder().setPort(0).start();
        String jdbc;
        try (var c = postgres.getPostgresDatabase().getConnection()) {
            jdbc = c.getMetaData().getURL();
        }
        int port;
        try (var socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            port = socket.getLocalPort();
        }
        base = "http://127.0.0.1:" + port;
        CatalogxApplication.start(
                new String[] {
                    "--server.port=" + port,
                    "--catalogx.database.url=" + jdbc,
                    "--catalogx.database.username=postgres",
                    "--catalogx.database.password=postgres",
                    "--catalogx.bootstrap.password=" + PASSWORD,
                    "--catalogx.sync.schedulerEnabled=false",
                    "--catalogx.maintenance.enabled=false",
                    "--catalogx.security.sharedLoginThrottle=false",
                    "--catalogx.results.directory="
                            + Files.createTempDirectory("catalogx-oidc-results-"),
                    "--catalogx.secrets.masterKey="
                            + Base64.getEncoder().encodeToString(new byte[32]),
                    "--catalogx.oidc.enabled=true",
                    "--catalogx.oidc.issuer=" + issuer,
                    "--catalogx.oidc.clientId=catalogx-test",
                    "--catalogx.oidc.redirectUri=" + base + "/api/v1/auth/oidc/callback",
                    "--catalogx.oidc.allowLoopbackHttp=true"
                });
        database = Solon.context().getBean(DatabaseConfiguration.class);
    }

    @AfterAll
    static void stop() throws Exception {
        try {
            if (Solon.app() != null) Solon.stopBlock(false, 0);
            if (database != null) assertTrue(database.closed());
        } finally {
            if (provider != null) provider.stop(0);
            if (postgres != null) postgres.close();
        }
    }

    @Test
    void completePkceLoginRejectsReplayAndBackchannelRevokesPlatformToken() throws Exception {
        scenario.set("valid");
        var cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        try (var browser =
                HttpClient.newBuilder()
                        .cookieHandler(cookies)
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build()) {
            var callback = roundtrip(browser);
            assertEquals(
                    "/login?sso=complete", callback.headers().firstValue("Location").orElseThrow());
            assertTrue(
                    callback.headers().allValues("Set-Cookie").stream()
                            .anyMatch(v -> v.contains("HttpOnly") && v.contains("SameSite=Lax")));
            String replayCookie =
                    String.join(
                            "; ",
                            cookies.getCookieStore().getCookies().stream()
                                    .map(c -> c.getName() + "=" + c.getValue())
                                    .toList());
            var logged =
                    browser.send(
                            HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/oidc/session"))
                                    .header("Origin", base)
                                    .header("Content-Type", "application/json")
                                    .POST(HttpRequest.BodyPublishers.ofString("{}"))
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            assertEquals(200, logged.statusCode(), logged.body());
            var document = JSON.readTree(logged.body());
            String token = document.path("token").asText(),
                    id = document.path("session").path("user").path("id").asText();
            assertFalse(document.path("session").path("user").path("administrator").asBoolean());
            var catalog = Solon.context().getBean(CatalogRepository.class);
            var account = catalog.userById(id).orElseThrow();
            assertEquals("OIDC", account.authenticationType());
            assertTrue(catalog.workspaces(id).isEmpty());
            var accounts = Solon.context().getBean(AccountService.class);
            assertThrows(
                    DomainException.class,
                    () -> accounts.authenticate(account.username(), PASSWORD));
            assertThrows(
                    DomainException.class,
                    () ->
                            accounts.password(
                                    Actor.from(account), PASSWORD, "DifferentPassword!123"));
            try (var attacker = HttpClient.newHttpClient()) {
                assertEquals(
                        401,
                        attacker.send(
                                        HttpRequest.newBuilder(
                                                        URI.create(
                                                                base + "/api/v1/auth/oidc/session"))
                                                .header("Origin", base)
                                                .header("Cookie", replayCookie)
                                                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                                                .build(),
                                        HttpResponse.BodyHandlers.ofString())
                                .statusCode());
            }
            assertEquals(200, me(browser, token).statusCode());
            var invalid = logout(browser, lastIdToken.get());
            assertEquals(401, invalid.statusCode());
            assertEquals(200, me(browser, token).statusCode());
            var claims =
                    new JWTClaimsSet.Builder()
                            .issuer(issuer)
                            .audience("catalogx-test")
                            .issueTime(new Date())
                            .jwtID(UUID.randomUUID().toString())
                            .subject("corp-user-001")
                            .claim(
                                    "events",
                                    Map.of(
                                            "http://schemas.openid.net/event/backchannel-logout",
                                            Map.of()))
                            .build();
            var jwt =
                    new SignedJWT(
                            new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                            claims);
            jwt.sign(new RSASSASigner(key));
            assertEquals(200, logout(browser, jwt.serialize()).statusCode());
            assertEquals(401, me(browser, token).statusCode());
            long revision = catalog.userById(id).orElseThrow().authVersion();
            assertEquals(200, logout(browser, jwt.serialize()).statusCode());
            assertEquals(revision, catalog.userById(id).orElseThrow().authVersion());
        }
    }

    @Test
    void invalidIssuerAudienceNonceExpiryAndSignatureNeverCreateLoginTicket() throws Exception {
        for (String invalid : List.of("issuer", "audience", "nonce", "expired", "signature")) {
            scenario.set(invalid);
            try (var browser =
                    HttpClient.newBuilder()
                            .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                            .build()) {
                var response = roundtrip(browser);
                assertEquals(
                        "/login?sso=failed",
                        response.headers().firstValue("Location").orElseThrow(),
                        invalid);
                assertEquals(
                        401,
                        browser.send(
                                        HttpRequest.newBuilder(
                                                        URI.create(
                                                                base + "/api/v1/auth/oidc/session"))
                                                .header("Origin", base)
                                                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                                                .build(),
                                        HttpResponse.BodyHandlers.ofString())
                                .statusCode());
            }
        }
        scenario.set("valid");
    }

    @Test
    void originAndStateBindingCannotBeReplacedByAnotherBrowser() throws Exception {
        scenario.set("valid");
        try (var browser =
                        HttpClient.newBuilder()
                                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                                .build();
                var other = HttpClient.newHttpClient()) {
            var start =
                    browser.send(
                            HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/oidc/start"))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            var authorized =
                    browser.send(
                            HttpRequest.newBuilder(
                                            URI.create(
                                                    start.headers()
                                                            .firstValue("Location")
                                                            .orElseThrow()))
                                    .GET()
                                    .build(),
                            HttpResponse.BodyHandlers.ofString());
            String callback = authorized.headers().firstValue("Location").orElseThrow();
            assertEquals(
                    "/login?sso=failed",
                    other.send(
                                    HttpRequest.newBuilder(URI.create(callback)).GET().build(),
                                    HttpResponse.BodyHandlers.ofString())
                            .headers()
                            .firstValue("Location")
                            .orElseThrow());
            var completed =
                    browser.send(
                            HttpRequest.newBuilder(URI.create(callback)).GET().build(),
                            HttpResponse.BodyHandlers.ofString());
            assertEquals(
                    "/login?sso=complete",
                    completed.headers().firstValue("Location").orElseThrow());
            assertEquals(
                    403,
                    browser.send(
                                    HttpRequest.newBuilder(
                                                    URI.create(base + "/api/v1/auth/oidc/session"))
                                            .header("Origin", "https://attacker.invalid")
                                            .POST(HttpRequest.BodyPublishers.ofString("{}"))
                                            .build(),
                                    HttpResponse.BodyHandlers.ofString())
                            .statusCode());
        }
    }

    private static HttpResponse<String> roundtrip(HttpClient browser) throws Exception {
        var start =
                browser.send(
                        HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/oidc/start"))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        assertEquals(302, start.statusCode(), start.body());
        var authorized =
                browser.send(
                        HttpRequest.newBuilder(
                                        URI.create(
                                                start.headers()
                                                        .firstValue("Location")
                                                        .orElseThrow()))
                                .GET()
                                .build(),
                        HttpResponse.BodyHandlers.ofString());
        return browser.send(
                HttpRequest.newBuilder(
                                URI.create(
                                        authorized.headers().firstValue("Location").orElseThrow()))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> me(HttpClient http, String token) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/me"))
                        .header("Authorization", "Bearer " + token)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> logout(HttpClient http, String token) throws Exception {
        return http.send(
                HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/oidc/backchannel"))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString("logout_token=" + encode(token)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static Map<String, String> form(String text) {
        Map<String, String> result = new HashMap<>();
        for (String part : text.split("&")) {
            String[] pair = part.split("=", 2);
            result.put(
                    URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                    pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "");
        }
        return result;
    }

    private static void respond(HttpExchange exchange, Object body) throws java.io.IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}

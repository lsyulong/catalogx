package io.catalogx.server.security;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jwt.*;

import io.catalogx.core.DomainException;

import org.noear.solon.annotation.Destroy;

import java.net.*;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.Flow;

/** OIDC authorization-code/PKCE client. RS256 only; never follows token-supplied key URLs. */
public final class OidcClient implements AutoCloseable {
    private static final ObjectMapper JSON =
            new ObjectMapper(
                    JsonFactory.builder()
                            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                            .streamReadConstraints(
                                    StreamReadConstraints.builder()
                                            .maxNestingDepth(16)
                                            .maxStringLength(16384)
                                            .build())
                            .build());
    private final OidcConfiguration configuration;
    private final HttpClient http =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
    private Metadata metadata;
    private Instant metadataAt = Instant.EPOCH;
    private JWKSet keys;
    private Instant keysAt = Instant.EPOCH;
    private Instant unknownKeyRefresh = Instant.EPOCH;

    private record Metadata(URI authorization, URI token, URI jwks) {}

    public OidcClient(OidcConfiguration configuration) {
        this.configuration = configuration;
    }

    private static DomainException invalid() {
        return new DomainException(401, "OIDC_TOKEN_INVALID", "企业身份验证未完成，请重新发起登录");
    }

    private void enabled() {
        if (!configuration.enabled()) throw new DomainException(404, "OIDC_DISABLED", "企业身份登录未启用");
    }

    private synchronized Metadata metadata() {
        enabled();
        if (metadata != null && metadataAt.isAfter(Instant.now().minusSeconds(600)))
            return metadata;
        String issuer = configuration.issuer();
        JsonNode document =
                send(
                        HttpRequest.newBuilder(
                                        URI.create(
                                                issuer.replaceAll("/$", "")
                                                        + "/.well-known/openid-configuration"))
                                .timeout(Duration.ofSeconds(8))
                                .GET()
                                .build());
        if (!issuer.equals(document.path("issuer").asText())
                || !has(document, "response_types_supported", "code")
                || !has(document, "code_challenge_methods_supported", "S256")
                || !has(document, "id_token_signing_alg_values_supported", "RS256"))
            throw new DomainException(
                    503, "OIDC_CONFIGURATION_INVALID", "身份源未声明所需的 Code、PKCE S256 和 RS256 能力");
        metadata =
                new Metadata(
                        endpoint(document.path("authorization_endpoint").asText()),
                        endpoint(document.path("token_endpoint").asText()),
                        endpoint(document.path("jwks_uri").asText()));
        metadataAt = Instant.now();
        return metadata;
    }

    private static boolean has(JsonNode document, String field, String expected) {
        if (!document.path(field).isArray()) return false;
        for (var item : document.path(field))
            if (item.isTextual() && expected.equals(item.textValue())) return true;
        return false;
    }

    private URI endpoint(String value) {
        var uri = OidcConfiguration.endpoint(value, configuration.allowLoopbackHttp());
        var issuer = URI.create(configuration.issuer());
        if (!uri.getScheme().equals(issuer.getScheme())
                || !uri.getRawAuthority().equals(issuer.getRawAuthority()))
            throw new DomainException(503, "OIDC_ENDPOINT_REJECTED", "身份端点须与已配置发行者同源");
        return uri;
    }

    public String authorize(String state, String nonce, String challenge) {
        var endpoint = metadata().authorization();
        return endpoint
                + "?response_type=code&scope=openid%20profile&client_id="
                + encode(configuration.clientId())
                + "&redirect_uri="
                + encode(configuration.redirectUri())
                + "&state="
                + encode(state)
                + "&nonce="
                + encode(nonce)
                + "&code_challenge="
                + encode(challenge)
                + "&code_challenge_method=S256";
    }

    public JWTClaimsSet exchange(String code, String verifier, String nonce, Instant created) {
        enabled();
        if (code == null || code.isBlank() || code.length() > 4096) throw invalid();
        var request =
                HttpRequest.newBuilder(metadata().token())
                        .timeout(Duration.ofSeconds(8))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .header("Accept", "application/json");
        if (!configuration.clientSecret().isEmpty())
            request.header(
                    "Authorization",
                    "Basic "
                            + Base64.getEncoder()
                                    .encodeToString(
                                            (encode(configuration.clientId())
                                                            + ":"
                                                            + encode(configuration.clientSecret()))
                                                    .getBytes(StandardCharsets.UTF_8)));
        var document =
                send(
                        request.POST(
                                        HttpRequest.BodyPublishers.ofString(
                                                "grant_type=authorization_code&client_id="
                                                        + encode(configuration.clientId())
                                                        + "&redirect_uri="
                                                        + encode(configuration.redirectUri())
                                                        + "&code="
                                                        + encode(code)
                                                        + "&code_verifier="
                                                        + encode(verifier)))
                                .build());
        if (!document.path("id_token").isTextual()) throw invalid();
        return verify(document.path("id_token").textValue(), nonce, created, false);
    }

    public JWTClaimsSet logout(String token) {
        enabled();
        return verify(token, null, Instant.now().minusSeconds(300), true);
    }

    private JWTClaimsSet verify(String token, String nonce, Instant created, boolean logout) {
        try {
            if (token == null
                    || token.length() > 16384
                    || !token.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"))
                throw invalid();
            String[] parts = token.split("\\.");
            if (parts[0].length() > 2048) throw invalid();
            JSON.readTree(Base64.getUrlDecoder().decode(parts[0]));
            JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
            var jwt = SignedJWT.parse(token);
            var header = jwt.getHeader();
            if (!JWSAlgorithm.RS256.equals(header.getAlgorithm())
                    || header.getKeyID() == null
                    || header.getKeyID().length() > 200
                    || header.getCriticalParams() != null && !header.getCriticalParams().isEmpty()
                    || Boolean.FALSE.equals(header.toJSONObject().get("b64"))) throw invalid();
            RSAKey key = key(header.getKeyID());
            if (key.toRSAPublicKey().getModulus().bitLength() < 2048
                    || !jwt.verify(new RSASSAVerifier(key.toRSAPublicKey()))) throw invalid();
            var claims = jwt.getJWTClaimsSet();
            Instant now = Instant.now();
            if (!configuration.issuer().equals(claims.getIssuer())
                    || claims.getAudience() == null
                    || claims.getAudience().isEmpty()
                    || claims.getAudience().size() > 10
                    || !claims.getAudience().contains(configuration.clientId())
                    || claims.getIssueTime() == null
                    || claims.getIssueTime().toInstant().isAfter(now.plusSeconds(60))
                    || claims.getIssueTime().toInstant().isBefore(created.minusSeconds(60)))
                throw invalid();
            var azp = claims.getClaim("azp");
            if ((!logout && claims.getAudience().size() > 1 || azp != null)
                    && !configuration.clientId().equals(azp)) throw invalid();
            if (claims.getNotBeforeTime() != null
                    && claims.getNotBeforeTime().toInstant().isAfter(now.plusSeconds(30)))
                throw invalid();
            if (claims.getExpirationTime() != null
                    && !claims.getExpirationTime().toInstant().isAfter(now.minusSeconds(30)))
                throw invalid();
            if (logout) {
                if (claims.getClaim("nonce") != null
                        || claims.getJWTID() == null
                        || claims.getJWTID().length() > 200
                        || !(claims.getClaim("events") instanceof Map<?, ?> events)
                        || !(events.get("http://schemas.openid.net/event/backchannel-logout")
                                instanceof Map<?, ?> event)
                        || !event.isEmpty()) throw invalid();
                String sid = optional(claims, "sid");
                String subject = claims.getSubject();
                if ((subject == null || subject.isBlank()) && sid.isEmpty()) throw invalid();
            } else if (claims.getExpirationTime() == null
                    || !equal(nonce, claims.getStringClaim("nonce"))
                    || claims.getSubject() == null
                    || claims.getSubject().isBlank()
                    || claims.getSubject().length() > 255
                    || claims.getSubject().chars().anyMatch(Character::isISOControl))
                throw invalid();
            return claims;
        } catch (DomainException error) {
            throw error;
        } catch (Exception error) {
            throw invalid();
        }
    }

    public static String optional(JWTClaimsSet claims, String field) {
        Object value = claims.getClaim(field);
        if (value == null) return "";
        if (!(value instanceof String text)
                || text.length() > 255
                || text.chars().anyMatch(Character::isISOControl)) throw invalid();
        return text;
    }

    private synchronized RSAKey key(String id) throws Exception {
        if (keys == null || keysAt.isBefore(Instant.now().minusSeconds(300))) {
            keys =
                    JWKSet.parse(
                            send(HttpRequest.newBuilder(metadata().jwks())
                                            .timeout(Duration.ofSeconds(8))
                                            .GET()
                                            .build())
                                    .toString());
            keysAt = Instant.now();
        }
        var matches = keys.getKeys().stream().filter(k -> id.equals(k.getKeyID())).toList();
        if (matches.isEmpty() && unknownKeyRefresh.isBefore(Instant.now().minusSeconds(30))) {
            unknownKeyRefresh = Instant.now();
            keys =
                    JWKSet.parse(
                            send(HttpRequest.newBuilder(metadata().jwks())
                                            .timeout(Duration.ofSeconds(8))
                                            .GET()
                                            .build())
                                    .toString());
            keysAt = Instant.now();
            matches = keys.getKeys().stream().filter(k -> id.equals(k.getKeyID())).toList();
        }
        if (matches.size() != 1
                || !(matches.get(0) instanceof RSAKey key)
                || key.isPrivate()
                || key.getKeyUse() != null && !KeyUse.SIGNATURE.equals(key.getKeyUse())
                || key.getAlgorithm() != null && !JWSAlgorithm.RS256.equals(key.getAlgorithm())
                || key.getKeyOperations() != null
                        && !key.getKeyOperations().contains(KeyOperation.VERIFY)) throw invalid();
        return key;
    }

    private JsonNode send(HttpRequest request) {
        try {
            var response = http.send(request, ignored -> new LimitedBody());
            if (response.statusCode() != 200)
                throw new DomainException(503, "OIDC_PROVIDER_UNAVAILABLE", "身份源拒绝请求或暂不可用");
            var document = JSON.readTree(response.body());
            if (document == null || !document.isObject())
                throw new DomainException(503, "OIDC_PROVIDER_UNAVAILABLE", "身份源响应不是 JSON 对象");
            return document;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new DomainException(503, "OIDC_PROVIDER_UNAVAILABLE", "身份请求已中断");
        } catch (java.io.IOException error) {
            throw new DomainException(503, "OIDC_PROVIDER_UNAVAILABLE", "身份源响应无效或超过预算");
        }
    }

    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate =
                HttpResponse.BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;

        public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            delegate.onSubscribe(s);
        }

        public void onNext(List<ByteBuffer> buffers) {
            for (var b : buffers) bytes += b.remaining();
            if (bytes > 65536) {
                subscription.cancel();
                delegate.onError(new java.io.IOException("OIDC body budget"));
            } else delegate.onNext(buffers);
        }

        public void onError(Throwable error) {
            delegate.onError(error);
        }

        public void onComplete() {
            delegate.onComplete();
        }
    }

    private static boolean equal(String a, String b) {
        return a != null
                && b != null
                && java.security.MessageDigest.isEqual(
                        a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    @Destroy
    @Override
    public void close() {
        http.close();
    }
}

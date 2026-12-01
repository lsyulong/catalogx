package io.catalogx.server.security;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.*;
import io.catalogx.core.connections.SecretBox;
import io.catalogx.core.identity.*;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.OffsetDateTime;
import java.util.*;

public final class OidcLoginService {
    private final OidcConfiguration configuration;
    private final OidcClient client;
    private final EnterpriseIdentityRepository repository;
    private final SecretBox secrets;
    private final AccountService accounts;
    private final CatalogRepository catalog;
    private final AccessService access;
    private final AccountSessions sessions;
    private final SecureRandom random = new SecureRandom();

    public OidcLoginService(
            OidcConfiguration configuration,
            OidcClient client,
            EnterpriseIdentityRepository repository,
            SecretBox secrets,
            AccountService accounts,
            CatalogRepository catalog,
            AccessService access,
            AccountSessions sessions) {
        this.configuration = configuration;
        this.client = client;
        this.repository = repository;
        this.secrets = secrets;
        this.accounts = accounts;
        this.catalog = catalog;
        this.access = access;
        this.sessions = sessions;
    }

    public OidcConfiguration configuration() {
        return configuration;
    }

    public record Start(String authorizationUrl, String browser) {
        @Override
        public String toString() {
            return "OidcStart[REDACTED]";
        }
    }

    public Start start() {
        enabled();
        String state = token(), browser = token(), nonce = token(), verifier = token();
        String id = hash(state);
        String ciphertext = secrets.encrypt("oidc-state:" + id, verifier);
        var now = OffsetDateTime.now();
        repository.state(
                new EnterpriseIdentityRepository.State(
                        id, hash(browser), nonce, ciphertext, now, now.plusMinutes(5)));
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(digest(verifier));
        return new Start(client.authorize(state, nonce, challenge), browser);
    }

    public String callback(String state, String code, String browser) {
        enabled();
        opaque(state);
        opaque(browser);
        var record = repository.consumeState(hash(state), hash(browser));
        String verifier = secrets.decrypt("oidc-state:" + record.id(), record.encryptedVerifier());
        var claims =
                client.exchange(code, verifier, record.nonce(), record.createdAt().toInstant());
        Set<String> groups = new HashSet<>();
        var rawGroups = claims.getClaim("groups");
        if (rawGroups != null) {
            if (!(rawGroups instanceof List<?> list) || list.size() > 1000) throw invalid();
            for (var raw : list) {
                if (!(raw instanceof String group) || group.length() > 255) throw invalid();
                groups.add(group);
            }
        }
        Map<String, String> roles = new HashMap<>();
        for (var mapping : configuration.groupMappings())
            if (groups.contains(mapping.group()))
                roles.merge(
                        mapping.workspaceId(),
                        mapping.role(),
                        (old, assigned) -> old.equals("EDITOR") ? old : assigned);
        Object raw = claims.getClaim("name");
        String name =
                raw instanceof String text ? text.replaceAll("[\\p{Cntrl}]", "").strip() : "企业用户";
        if (name.isBlank()) name = "企业用户";
        if (name.length() > 80) name = name.substring(0, 80);
        var user =
                repository.resolve(
                        configuration.issuer(),
                        claims.getSubject(),
                        name,
                        roles,
                        OidcClient.optional(claims, "sid"),
                        configuration.autoProvision());
        revoke(user);
        String ticket = token();
        repository.ticket(
                new EnterpriseIdentityRepository.Ticket(
                        hash(ticket),
                        hash(browser),
                        user.id(),
                        user.authVersion(),
                        OffsetDateTime.now().plusSeconds(30)));
        return ticket;
    }

    public UserAccount consume(String ticket, String browser, String origin) {
        enabled();
        if (!configuration.origin().equals(origin)) throw DomainException.denied();
        opaque(ticket);
        opaque(browser);
        var record = repository.consumeTicket(hash(ticket), hash(browser));
        return accounts.authenticated(record.userId(), record.authVersion());
    }

    public void logout(String token) {
        var claims = client.logout(token);
        String subject = claims.getSubject();
        if (subject != null
                && (subject.length() > 255 || subject.chars().anyMatch(Character::isISOControl)))
            throw invalid();
        for (var user :
                repository.logout(
                        configuration.issuer(),
                        subject,
                        OidcClient.optional(claims, "sid"),
                        hash(configuration.issuer() + ":" + claims.getJWTID()))) revoke(user);
    }

    public PageSlice<EnterpriseIdentityRepository.Identity> identities(
            Actor actor, int page, int size) {
        access.requireAdministrator(actor);
        AssetService.requirePage(page, size);
        return repository.identities(page, size);
    }

    public EnterpriseIdentityRepository.Identity link(
            Actor actor, String subject, String userId, Long version) {
        enabled();
        access.requireAdministrator(actor);
        if (subject == null
                || subject.isBlank()
                || subject.length() > 255
                || subject.chars().anyMatch(Character::isISOControl)
                || version == null
                || version < 0) throw DomainException.invalid("请提供准确的 subject、账号及版本");
        var result =
                repository.link(actor, configuration.issuer(), subject, Checks.id(userId), version);
        revoke(catalog.userById(result.userId()).orElseThrow());
        return result;
    }

    public EnterpriseIdentityRepository.Identity status(
            Actor actor, String id, Long version, Boolean enabled) {
        access.requireAdministrator(actor);
        if (version == null || version < 0 || enabled == null)
            throw DomainException.invalid("请提供身份版本与状态");
        var result = repository.status(actor, Checks.id(id), version, enabled);
        revoke(catalog.userById(result.userId()).orElseThrow());
        return result;
    }

    private void revoke(UserAccount user) {
        try {
            sessions.revoked(user.id(), user.authVersion());
        } catch (RuntimeException error) {
            System.getLogger(getClass().getName())
                    .log(System.Logger.Level.WARNING, "OIDC runtime revocation cleanup pending");
        }
    }

    private void enabled() {
        if (!configuration.enabled()) throw new DomainException(404, "OIDC_DISABLED", "企业身份登录未启用");
    }

    private String token() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static void opaque(String value) {
        if (value == null || !value.matches("[A-Za-z0-9_-]{43}"))
            throw new DomainException(401, "OIDC_BROWSER_BINDING_INVALID", "企业身份验证未完成，请重新发起登录");
    }

    public static String hash(String value) {
        return HexFormat.of().formatHex(digest(value));
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static DomainException invalid() {
        return new DomainException(401, "OIDC_LOGIN_INVALID", "企业身份验证未完成，请重新发起登录");
    }
}

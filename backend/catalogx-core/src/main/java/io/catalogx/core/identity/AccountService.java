package io.catalogx.core.identity;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.AssetService;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.workspace.Workspace;

import java.util.UUID;

public final class AccountService {
    private final CatalogRepository repository;
    private final PasswordHasher passwords;
    private final AccessService access;
    private final String dummyHash;
    private final AccountSessions sessions;

    public AccountService(
            CatalogRepository repository,
            PasswordHasher passwords,
            AccessService access,
            AccountSessions sessions) {
        this.repository = repository;
        this.sessions = sessions;
        this.passwords = passwords;
        this.access = access;
        dummyHash = passwords.hash(UUID.randomUUID().toString());
    }

    public UserAccount authenticate(String username, String password) {
        String normalized = Checks.username(username);
        if (password == null || password.length() > 128) throw invalidLogin();
        var user = repository.userByUsername(normalized);
        boolean verified =
                passwords.verify(
                        password,
                        user.filter(u -> !u.authenticationType().equals("OIDC"))
                                .map(UserAccount::passwordHash)
                                .orElse(dummyHash));
        if (!verified || user.isEmpty() || !user.get().enabled()) throw invalidLogin();
        return user.get();
    }

    public Actor actor(String id) {
        return repository
                .userById(id)
                .filter(UserAccount::enabled)
                .map(Actor::from)
                .orElseThrow(AccountService::invalidLogin);
    }

    public void bootstrap(String username, String password) {
        if (repository.userCount() > 0) return;
        validatePassword(password);
        UserAccount owner =
                new UserAccount(
                        UUID.randomUUID().toString(),
                        Checks.username(username),
                        "平台管理员",
                        passwords.hash(password),
                        true,
                        true);
        repository.bootstrap(
                owner,
                new Workspace(
                        UUID.randomUUID().toString(), "default", "默认工作空间", Workspace.Role.OWNER));
    }

    public Actor createUser(
            String username,
            String displayName,
            String password,
            boolean requireChange,
            Actor actor) {
        access.requireAdministrator(actor);
        validatePassword(password);
        var user =
                new UserAccount(
                        UUID.randomUUID().toString(),
                        Checks.username(username),
                        Checks.text(displayName, "显示名称", 80),
                        passwords.hash(password),
                        true,
                        false,
                        0,
                        0,
                        requireChange);
        repository.createUser(user, actor);
        return Actor.from(user);
    }

    public UserAccount authenticated(String id, long revision) {
        return repository
                .userById(id)
                .filter(u -> u.enabled() && u.authVersion() == revision)
                .orElseThrow(() -> new DomainException(401, "SESSION_REVOKED", "登录已失效，请重新登录"));
    }

    public PublicUser profile(Actor actor) {
        return publicUser(repository.userById(actor.id()).orElseThrow(DomainException::missing));
    }

    public PublicUser rename(Actor actor, Long version, String name) {
        requireVersion(version);
        return publicUser(
                repository.renameUser(actor.id(), version, Checks.text(name, "显示名称", 80), actor));
    }

    public PublicUser manage(
            Actor actor,
            String id,
            Long version,
            String name,
            Boolean enabled,
            Boolean administrator) {
        access.requireAdministrator(actor);
        requireVersion(version);
        if (enabled == null || administrator == null) throw DomainException.invalid("请提供账号状态与平台角色");
        var before = repository.userById(Checks.id(id)).orElseThrow(DomainException::missing);
        var after =
                repository.manageUser(
                        id, version, Checks.text(name, "显示名称", 80), enabled, administrator, actor);
        if (after.authVersion() != before.authVersion()) revokeRuntime(after);
        return publicUser(after);
    }

    public PublicUser reset(
            Actor actor, String id, Long version, String password, boolean requireChange) {
        access.requireAdministrator(actor);
        requireVersion(version);
        validatePassword(password);
        if (repository
                .userById(Checks.id(id))
                .orElseThrow(DomainException::missing)
                .authenticationType()
                .equals("OIDC")) throw DomainException.invalid("企业身份账号的密码由身份源管理");
        var after =
                repository.changePassword(
                        Checks.id(id),
                        version,
                        passwords.hash(password),
                        requireChange,
                        true,
                        actor);
        revokeRuntime(after);
        return publicUser(after);
    }

    public void password(Actor actor, String currentPassword, String newPassword) {
        validatePassword(newPassword);
        var user = repository.userById(actor.id()).orElseThrow(DomainException::missing);
        if (user.authenticationType().equals("OIDC"))
            throw DomainException.invalid("企业身份账号的密码由身份源管理");
        if (currentPassword == null
                || currentPassword.length() > 128
                || !passwords.verify(currentPassword, user.passwordHash()))
            throw DomainException.invalid("当前密码不正确");
        if (currentPassword.equals(newPassword)) throw DomainException.invalid("新密码不能与当前密码相同");
        revokeRuntime(
                repository.changePassword(
                        actor.id(),
                        user.version(),
                        passwords.hash(newPassword),
                        false,
                        false,
                        actor));
    }

    public PublicUser revoke(Actor actor, String id, Long version) {
        if (!actor.id().equals(id)) access.requireAdministrator(actor);
        requireVersion(version);
        var after = repository.revokeSessions(Checks.id(id), version, actor);
        revokeRuntime(after);
        return publicUser(after);
    }

    public PageSlice<io.catalogx.core.audit.AuditEvent> audit(Actor actor, int page, int size) {
        access.requireAdministrator(actor);
        AssetService.requirePage(page, size);
        return repository.platformAudit(page, size);
    }

    private void revokeRuntime(UserAccount user) {
        try {
            sessions.revoked(user.id(), user.authVersion());
        } catch (RuntimeException error) {
            System.getLogger(getClass().getName())
                    .log(
                            System.Logger.Level.WARNING,
                            "Runtime credential cleanup pending: " + user.id());
        }
    }

    private static void requireVersion(Long version) {
        if (version == null || version < 0) throw DomainException.invalid("请提供账号版本号");
    }

    private static PublicUser publicUser(UserAccount user) {
        return new PublicUser(
                user.id(),
                user.username(),
                user.displayName(),
                user.enabled(),
                user.administrator(),
                user.mustChangePassword(),
                user.version(),
                user.authenticationType());
    }

    public PageSlice<PublicUser> users(Actor actor, String search, int page, int size) {
        access.requireAdministrator(actor);
        AssetService.requirePage(page, size);
        var result = repository.users(Checks.optionalText(search, 120), page, size);
        return new PageSlice<>(
                result.items().stream().map(AccountService::publicUser).toList(),
                result.total(),
                page,
                size);
    }

    public record PublicUser(
            String id,
            String username,
            String displayName,
            boolean enabled,
            boolean administrator,
            boolean mustChangePassword,
            long version,
            String authenticationType) {}

    private static void validatePassword(String password) {
        if (password == null || password.length() < 12 || password.length() > 128)
            throw DomainException.invalid("密码长度须为 12–128 字符；首次启动必须设置管理员密码");
    }

    private static DomainException invalidLogin() {
        return new DomainException(401, "INVALID_CREDENTIALS", "用户名或密码错误，或账号不可用");
    }
}

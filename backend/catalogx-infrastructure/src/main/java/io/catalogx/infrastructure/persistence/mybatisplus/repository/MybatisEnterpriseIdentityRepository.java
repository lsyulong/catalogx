package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import io.catalogx.core.*;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.OffsetDateTime;
import java.util.*;

@Component
public class MybatisEnterpriseIdentityRepository implements EnterpriseIdentityRepository {
    @Db("catalogx")
    private OidcStateMapper states;

    @Db("catalogx")
    private OidcTicketMapper tickets;

    @Db("catalogx")
    private ExternalIdentityMapper identities;

    @Db("catalogx")
    private OidcSidMapper sessions;

    @Db("catalogx")
    private OidcLogoutReplayMapper replays;

    @Db("catalogx")
    private UserMapper users;

    @Db("catalogx")
    private MembershipMapper members;

    @Db("catalogx")
    private WorkspaceMapper workspaces;

    @Db("catalogx")
    private LoginWindowMapper windows;

    @Inject private CatalogRepository catalog;

    private static DomainException invalid() {
        return new DomainException(401, "OIDC_LOGIN_INVALID", "企业身份验证未完成，请重新发起登录");
    }

    @Override
    @Transaction
    public void state(State value) {
        users.lockAccounts();
        states.delete(
                Wrappers.<OidcStateEntity>lambdaQuery()
                        .lt(OidcStateEntity::getExpiresAt, OffsetDateTime.now()));
        if (states.selectCount(Wrappers.emptyWrapper()) >= 4096)
            throw new DomainException(429, "LOGIN_CAPACITY", "登录事务过多，请稍后重试");
        var row = new OidcStateEntity();
        row.setId(value.id());
        row.setBrowserHash(value.browserHash());
        row.setNonce(value.nonce());
        row.setEncryptedVerifier(value.encryptedVerifier());
        row.setCreatedAt(value.createdAt());
        row.setExpiresAt(value.expiresAt());
        states.insert(row);
    }

    @Override
    @Transaction
    public State consumeState(String hash, String browser) {
        var row =
                states.selectOne(
                        Wrappers.<OidcStateEntity>lambdaQuery()
                                .eq(OidcStateEntity::getId, hash)
                                .eq(OidcStateEntity::getBrowserHash, browser)
                                .gt(OidcStateEntity::getExpiresAt, OffsetDateTime.now())
                                .last("FOR UPDATE"));
        if (row == null) throw invalid();
        if (states.delete(
                        Wrappers.<OidcStateEntity>lambdaQuery()
                                .eq(OidcStateEntity::getId, hash)
                                .eq(OidcStateEntity::getBrowserHash, browser)
                                .gt(OidcStateEntity::getExpiresAt, OffsetDateTime.now()))
                != 1) throw invalid();
        return new State(
                row.getId(),
                row.getBrowserHash(),
                row.getNonce(),
                row.getEncryptedVerifier(),
                row.getCreatedAt(),
                row.getExpiresAt());
    }

    @Override
    @Transaction
    public void ticket(Ticket value) {
        tickets.delete(
                Wrappers.<OidcTicketEntity>lambdaQuery()
                        .lt(OidcTicketEntity::getExpiresAt, OffsetDateTime.now()));
        var row = new OidcTicketEntity();
        row.setId(value.id());
        row.setBrowserHash(value.browserHash());
        row.setUserId(value.userId());
        row.setAuthVersion(value.authVersion());
        row.setExpiresAt(value.expiresAt());
        tickets.insert(row);
    }

    @Override
    @Transaction
    public Ticket consumeTicket(String hash, String browser) {
        var row =
                tickets.selectOne(
                        Wrappers.<OidcTicketEntity>lambdaQuery()
                                .eq(OidcTicketEntity::getId, hash)
                                .eq(OidcTicketEntity::getBrowserHash, browser)
                                .gt(OidcTicketEntity::getExpiresAt, OffsetDateTime.now())
                                .last("FOR UPDATE"));
        if (row == null) throw invalid();
        if (tickets.delete(
                        Wrappers.<OidcTicketEntity>lambdaQuery()
                                .eq(OidcTicketEntity::getId, hash)
                                .eq(OidcTicketEntity::getBrowserHash, browser)
                                .gt(OidcTicketEntity::getExpiresAt, OffsetDateTime.now()))
                != 1) throw invalid();
        return new Ticket(
                row.getId(),
                row.getBrowserHash(),
                row.getUserId(),
                row.getAuthVersion(),
                row.getExpiresAt());
    }

    private void administrator(Actor actor) {
        users.lockAccounts();
        var row = users.selectById(actor.id());
        if (row == null
                || !row.getEnabled()
                || !row.getAdministrator()
                || row.getMustChangePassword()) throw DomainException.denied();
    }

    private UserAccount bump(String id) {
        var user = catalog.userById(id).orElseThrow(DomainException::missing);
        if (users.update(
                        Wrappers.<UserEntity>lambdaUpdate()
                                .eq(UserEntity::getId, id)
                                .eq(UserEntity::getVersion, user.version())
                                .eq(UserEntity::getAuthVersion, user.authVersion())
                                .set(UserEntity::getVersion, user.version() + 1)
                                .set(UserEntity::getAuthVersion, user.authVersion() + 1))
                != 1) throw DomainException.conflict();
        return catalog.userById(id).orElseThrow();
    }

    @Override
    @Transaction
    public UserAccount resolve(
            String issuer,
            String subject,
            String name,
            Map<String, String> roles,
            String sid,
            boolean autoProvision) {
        users.lockAccounts();
        var identity =
                identities.selectOne(
                        Wrappers.<ExternalIdentityEntity>lambdaQuery()
                                .eq(ExternalIdentityEntity::getIssuer, issuer)
                                .eq(ExternalIdentityEntity::getSubject, subject));
        if (identity == null) {
            if (!autoProvision) throw invalid();
            String id = UUID.randomUUID().toString();
            var row = new UserEntity();
            row.setId(id);
            row.setUsername("oidc_" + UUID.randomUUID().toString().replace("-", ""));
            row.setDisplayName(name);
            row.setPasswordHash("!OIDC");
            row.setEnabled(true);
            row.setAdministrator(false);
            row.setVersion(0L);
            row.setAuthVersion(0L);
            row.setMustChangePassword(false);
            row.setAuthenticationType("OIDC");
            users.insert(row);
            identity = new ExternalIdentityEntity();
            identity.setId(UUID.randomUUID().toString());
            identity.setIssuer(issuer);
            identity.setSubject(subject);
            identity.setUserId(id);
            identity.setEnabled(true);
            identity.setVersion(0L);
            identities.insert(identity);
            catalog.recordEvent(
                    null,
                    new Actor(id, name, false),
                    "OIDC_ACCOUNT_PROVISIONED",
                    id,
                    "基于已验证发行者和 subject 创建无管理员权限的企业账号");
        }
        if (!identity.getEnabled()) throw invalid();
        users.selectOne(
                Wrappers.<UserEntity>lambdaQuery()
                        .eq(UserEntity::getId, identity.getUserId())
                        .last("FOR NO KEY UPDATE"));
        var user =
                catalog.userById(identity.getUserId())
                        .filter(UserAccount::enabled)
                        .orElseThrow(MybatisEnterpriseIdentityRepository::invalid);
        boolean changed = false;
        var actor = Actor.from(user);
        for (var old :
                members.selectList(
                        Wrappers.<MembershipEntity>lambdaQuery()
                                .eq(MembershipEntity::getUserId, user.id())
                                .eq(MembershipEntity::getAuthOrigin, "OIDC"))) {
            String role = roles.get(old.getWorkspaceId());
            if (role == null) {
                if (members.delete(
                                Wrappers.<MembershipEntity>lambdaQuery()
                                        .eq(MembershipEntity::getId, old.getId())
                                        .eq(MembershipEntity::getWorkspaceId, old.getWorkspaceId())
                                        .eq(MembershipEntity::getUserId, user.id())
                                        .eq(MembershipEntity::getAuthOrigin, "OIDC")
                                        .ne(MembershipEntity::getRole, "OWNER"))
                        == 1) {
                    changed = true;
                    catalog.recordEvent(
                            old.getWorkspaceId(),
                            actor,
                            "OIDC_MEMBERSHIP_REMOVED",
                            user.id(),
                            "身份属性不再匹配显式空间映射");
                }
            }
        }
        for (var mapping : roles.entrySet()) {
            if (!Set.of("EDITOR", "VIEWER").contains(mapping.getValue())
                    || workspaces.selectById(mapping.getKey()) == null)
                throw new DomainException(503, "OIDC_ROLE_MAPPING_INVALID", "企业身份空间映射无效");
            var member =
                    members.selectOne(
                            Wrappers.<MembershipEntity>lambdaQuery()
                                    .eq(MembershipEntity::getWorkspaceId, mapping.getKey())
                                    .eq(MembershipEntity::getUserId, user.id()));
            if (member == null) {
                member = new MembershipEntity();
                member.setId(UUID.randomUUID().toString());
                member.setWorkspaceId(mapping.getKey());
                member.setUserId(user.id());
                member.setRole(mapping.getValue());
                member.setAuthOrigin("OIDC");
                members.insert(member);
                changed = true;
                catalog.recordEvent(
                        mapping.getKey(),
                        actor,
                        "OIDC_MEMBERSHIP_MAPPED",
                        user.id(),
                        "按显式配置映射空间角色");
            } else if (member.getAuthOrigin().equals("OIDC")
                    && !member.getRole().equals(mapping.getValue())) {
                if (members.update(
                                Wrappers.<MembershipEntity>lambdaUpdate()
                                        .eq(MembershipEntity::getId, member.getId())
                                        .eq(MembershipEntity::getWorkspaceId, mapping.getKey())
                                        .eq(MembershipEntity::getUserId, user.id())
                                        .eq(MembershipEntity::getAuthOrigin, "OIDC")
                                        .eq(MembershipEntity::getRole, member.getRole())
                                        .set(MembershipEntity::getRole, mapping.getValue()))
                        != 1) throw DomainException.conflict();
                changed = true;
                catalog.recordEvent(
                        mapping.getKey(), actor, "OIDC_MEMBERSHIP_MAPPED", user.id(), "更新身份属性映射角色");
            }
        }
        if (changed) user = bump(user.id());
        if (sid != null && !sid.isBlank()) {
            var old =
                    sessions.selectOne(
                            Wrappers.<OidcSidEntity>lambdaQuery()
                                    .eq(OidcSidEntity::getIssuer, issuer)
                                    .eq(OidcSidEntity::getSid, sid)
                                    .eq(OidcSidEntity::getUserId, user.id()));
            if (old == null) {
                old = new OidcSidEntity();
                old.setId(UUID.randomUUID().toString());
                old.setIssuer(issuer);
                old.setSid(sid);
                old.setUserId(user.id());
                old.setExpiresAt(OffsetDateTime.now().plusHours(9));
                sessions.insert(old);
            } else
                sessions.update(
                        Wrappers.<OidcSidEntity>lambdaUpdate()
                                .eq(OidcSidEntity::getId, old.getId())
                                .eq(OidcSidEntity::getUserId, user.id())
                                .eq(OidcSidEntity::getIssuer, issuer)
                                .set(
                                        OidcSidEntity::getExpiresAt,
                                        OffsetDateTime.now().plusHours(9)));
        }
        catalog.recordEvent(
                null,
                Actor.from(user),
                "OIDC_IDENTITY_VERIFIED",
                identity.getId(),
                "完成企业身份验证与本地账号状态核对");
        return user;
    }

    @Override
    public PageSlice<Identity> identities(int page, int size) {
        var r =
                identities.selectPage(
                        new Page<>(page, size),
                        Wrappers.<ExternalIdentityEntity>lambdaQuery()
                                .orderByAsc(ExternalIdentityEntity::getIssuer)
                                .orderByAsc(ExternalIdentityEntity::getSubject));
        return new PageSlice<>(
                r.getRecords().stream().map(MybatisEnterpriseIdentityRepository::identity).toList(),
                r.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public Identity link(Actor actor, String issuer, String subject, String userId, long version) {
        administrator(actor);
        var user = catalog.userById(userId).orElseThrow(DomainException::missing);
        if (user.version() != version) throw DomainException.conflict();
        if (user.administrator()) throw DomainException.invalid("应急管理员账号不能绑定外部身份，请使用独立企业账号");
        if (identities.selectCount(
                        Wrappers.<ExternalIdentityEntity>lambdaQuery()
                                .eq(ExternalIdentityEntity::getIssuer, issuer)
                                .eq(ExternalIdentityEntity::getSubject, subject))
                > 0) throw DomainException.conflict();
        var row = new ExternalIdentityEntity();
        row.setId(UUID.randomUUID().toString());
        row.setIssuer(issuer);
        row.setSubject(subject);
        row.setUserId(userId);
        row.setEnabled(true);
        row.setVersion(0L);
        identities.insert(row);
        bump(userId);
        catalog.recordEvent(
                null, actor, "OIDC_IDENTITY_LINKED", row.getId(), "显式绑定已核实的企业 subject；不依据邮箱自动关联");
        return identity(row);
    }

    @Override
    @Transaction
    public Identity status(Actor actor, String id, long version, boolean enabled) {
        administrator(actor);
        var row = identities.selectById(id);
        if (row == null) throw DomainException.missing();
        if (identities.update(
                        Wrappers.<ExternalIdentityEntity>lambdaUpdate()
                                .eq(ExternalIdentityEntity::getId, id)
                                .eq(ExternalIdentityEntity::getVersion, version)
                                .set(ExternalIdentityEntity::getEnabled, enabled)
                                .set(ExternalIdentityEntity::getVersion, version + 1))
                != 1) throw DomainException.conflict();
        bump(row.getUserId());
        catalog.recordEvent(
                null,
                actor,
                enabled ? "OIDC_IDENTITY_ENABLED" : "OIDC_IDENTITY_DISABLED",
                id,
                "变更身份绑定状态并撤销现有平台会话");
        return identity(identities.selectById(id));
    }

    @Override
    @Transaction
    public List<UserAccount> logout(String issuer, String subject, String sid, String replayId) {
        users.lockAccounts();
        if (replays.selectById(replayId) != null) return List.of();
        var replay = new OidcLogoutReplayEntity();
        replay.setId(replayId);
        replay.setExpiresAt(OffsetDateTime.now().plusDays(1));
        replays.insert(replay);
        Set<String> ids = new HashSet<>();
        if (subject != null && !subject.isBlank())
            for (var id :
                    identities.selectList(
                            Wrappers.<ExternalIdentityEntity>lambdaQuery()
                                    .eq(ExternalIdentityEntity::getIssuer, issuer)
                                    .eq(ExternalIdentityEntity::getSubject, subject)))
                ids.add(id.getUserId());
        else if (sid != null && !sid.isBlank())
            for (var session :
                    sessions.selectList(
                            Wrappers.<OidcSidEntity>lambdaQuery()
                                    .eq(OidcSidEntity::getIssuer, issuer)
                                    .eq(OidcSidEntity::getSid, sid)
                                    .gt(OidcSidEntity::getExpiresAt, OffsetDateTime.now())))
                ids.add(session.getUserId());
        List<UserAccount> revoked = new ArrayList<>();
        for (String id : ids) {
            var user = bump(id);
            revoked.add(user);
            catalog.recordEvent(
                    null,
                    Actor.from(user),
                    "OIDC_BACKCHANNEL_LOGOUT",
                    id,
                    "已验证身份源退出事件，撤销本地会话和运行身份");
        }
        return revoked;
    }

    @Override
    public boolean throttle(String hash, long window, int limit) {
        return windows.acquire(hash, window, limit) <= limit;
    }

    private static Identity identity(ExternalIdentityEntity e) {
        return new Identity(
                e.getId(),
                e.getIssuer(),
                e.getSubject(),
                e.getUserId(),
                e.getEnabled(),
                e.getVersion());
    }
}

package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.DomainException;
import io.catalogx.core.assets.Asset;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.audit.AuditEvent;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.identity.UserAccount;
import io.catalogx.core.workspace.Workspace;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.AssetEntity;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.AuditEntity;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.MembershipEntity;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.UserEntity;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.WorkspaceEntity;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.AssetMapper;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.AuditMapper;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.MembershipMapper;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.UserMapper;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.WorkspaceMapper;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

@Component
public class MybatisCatalogRepository implements CatalogRepository {
    @Override
    public Ownership ownership(String workspace) {
        var owner =
                memberships.selectOne(
                        Wrappers.<MembershipEntity>lambdaQuery()
                                .eq(MembershipEntity::getWorkspaceId, workspace)
                                .eq(MembershipEntity::getRole, "OWNER"));
        if (owner == null) throw DomainException.missing();
        return new Ownership(
                owner.getUserId(), workspaces.selectById(workspace).getOwnershipVersion());
    }

    @Override
    @Transaction
    public Ownership transferOwnership(
            String workspace, String targetId, long version, Actor actor) {
        if (accountGuard(actor, false).getMustChangePassword()) throw DomainException.denied();
        workspaces.lockWrites(workspace);
        if (workspaces.selectOne(
                        Wrappers.<WorkspaceEntity>lambdaQuery()
                                .eq(WorkspaceEntity::getId, workspace)
                                .last("FOR UPDATE"))
                == null) throw DomainException.missing();
        var before = ownership(workspace);
        if (!before.ownerId().equals(actor.id())) throw DomainException.denied();
        if (before.version() != version) throw DomainException.conflict();
        if (targetId.equals(actor.id())) throw DomainException.invalid("请选择其他已启用成员");
        var target = users.selectById(targetId);
        if (target == null || !target.getEnabled() || target.getMustChangePassword())
            throw DomainException.invalid("接收方须已启用并完成首次改密");
        var member =
                memberships.selectOne(
                        Wrappers.<MembershipEntity>lambdaQuery()
                                .eq(MembershipEntity::getWorkspaceId, workspace)
                                .eq(MembershipEntity::getUserId, targetId));
        if (member == null) throw DomainException.invalid("请先将接收方加入此工作空间");
        if (memberships.update(
                        Wrappers.<MembershipEntity>lambdaUpdate()
                                .eq(MembershipEntity::getWorkspaceId, workspace)
                                .eq(MembershipEntity::getUserId, actor.id())
                                .eq(MembershipEntity::getRole, "OWNER")
                                .set(MembershipEntity::getRole, "EDITOR")
                                .set(MembershipEntity::getAuthOrigin, "LOCAL"))
                != 1) throw DomainException.conflict();
        if (memberships.update(
                        Wrappers.<MembershipEntity>lambdaUpdate()
                                .eq(MembershipEntity::getWorkspaceId, workspace)
                                .eq(MembershipEntity::getId, member.getId())
                                .eq(MembershipEntity::getRole, member.getRole())
                                .set(MembershipEntity::getRole, "OWNER")
                                .set(MembershipEntity::getAuthOrigin, "LOCAL"))
                != 1) throw DomainException.conflict();
        if (workspaces.update(
                        Wrappers.<WorkspaceEntity>lambdaUpdate()
                                .eq(WorkspaceEntity::getId, workspace)
                                .eq(WorkspaceEntity::getOwnershipVersion, version)
                                .set(WorkspaceEntity::getOwnershipVersion, version + 1))
                != 1) throw DomainException.conflict();
        audit(workspace, actor, "WORKSPACE_OWNERSHIP_TRANSFERRED", targetId, "转移空间所有权；原所有者保留编辑者权限");
        return new Ownership(targetId, version + 1);
    }

    private UserEntity accountGuard(Actor actor, boolean administrator) {
        users.lockAccounts();
        var row = users.selectById(actor.id());
        if (row == null
                || !row.getEnabled()
                || (administrator && (!row.getAdministrator() || row.getMustChangePassword())))
            throw DomainException.denied();
        return row;
    }

    private UserEntity account(String id, long version) {
        var row = users.selectById(id);
        if (row == null) throw DomainException.missing();
        if (row.getVersion() != version) throw DomainException.conflict();
        return row;
    }

    @Override
    @Transaction
    public UserAccount manageUser(
            String id,
            long version,
            String displayName,
            boolean enabled,
            boolean administrator,
            Actor actor) {
        accountGuard(actor, true);
        var row = account(id, version);
        if (row.getEnabled() && row.getAdministrator() && (!enabled || !administrator)) {
            if (users.selectCount(
                            Wrappers.<UserEntity>lambdaQuery()
                                    .eq(UserEntity::getEnabled, true)
                                    .eq(UserEntity::getAdministrator, true))
                    <= 1) throw new DomainException(409, "LAST_ADMINISTRATOR", "必须保留至少一个启用的平台管理员");
            if (id.equals(actor.id())) throw DomainException.invalid("本人停用或降级请由其他管理员执行");
        }
        if (row.getEnabled() && !enabled && users.soleOwnerWorkspaces(id) > 0)
            throw new DomainException(409, "WORKSPACE_HANDOFF_REQUIRED", "请先交接该账号拥有的工作空间，再停用账号");
        boolean security = row.getEnabled() != enabled || row.getAdministrator() != administrator;
        if (users.update(
                        Wrappers.<UserEntity>lambdaUpdate()
                                .eq(UserEntity::getId, id)
                                .eq(UserEntity::getVersion, version)
                                .set(UserEntity::getDisplayName, displayName)
                                .set(UserEntity::getEnabled, enabled)
                                .set(UserEntity::getAdministrator, administrator)
                                .set(UserEntity::getVersion, version + 1)
                                .set(
                                        UserEntity::getAuthVersion,
                                        row.getAuthVersion() + (security ? 1 : 0)))
                != 1) throw DomainException.conflict();
        audit(null, actor, "ACCOUNT_UPDATED", id, security ? "更新账号状态或平台角色并撤销登录会话" : "更新账号显示名称");
        return user(users.selectById(id));
    }

    @Override
    @Transaction
    public UserAccount renameUser(String id, long version, String displayName, Actor actor) {
        var acting = accountGuard(actor, false);
        if (!id.equals(actor.id()) || acting.getMustChangePassword())
            throw DomainException.denied();
        account(id, version);
        if (users.update(
                        Wrappers.<UserEntity>lambdaUpdate()
                                .eq(UserEntity::getId, id)
                                .eq(UserEntity::getVersion, version)
                                .set(UserEntity::getDisplayName, displayName)
                                .set(UserEntity::getVersion, version + 1))
                != 1) throw DomainException.conflict();
        audit(null, actor, "ACCOUNT_PROFILE_UPDATED", id, "修改本人显示名称");
        return user(users.selectById(id));
    }

    @Override
    @Transaction
    public UserAccount changePassword(
            String id,
            long version,
            String passwordHash,
            boolean mustChange,
            boolean administrative,
            Actor actor) {
        accountGuard(actor, administrative);
        var row = account(id, version);
        if (administrative && id.equals(actor.id())) throw DomainException.invalid("请在账号安全中修改本人密码");
        if (!administrative && !id.equals(actor.id())) throw DomainException.denied();
        if (users.update(
                        Wrappers.<UserEntity>lambdaUpdate()
                                .eq(UserEntity::getId, id)
                                .eq(UserEntity::getVersion, version)
                                .set(UserEntity::getPasswordHash, passwordHash)
                                .set(UserEntity::getMustChangePassword, mustChange)
                                .set(UserEntity::getAuthVersion, row.getAuthVersion() + 1)
                                .set(UserEntity::getVersion, version + 1))
                != 1) throw DomainException.conflict();
        audit(
                null,
                actor,
                administrative ? "ACCOUNT_PASSWORD_RESET" : "ACCOUNT_PASSWORD_CHANGED",
                id,
                administrative ? "重置账号密码并撤销登录会话" : "修改本人密码并撤销登录会话");
        return user(users.selectById(id));
    }

    @Override
    @Transaction
    public UserAccount revokeSessions(String id, long version, Actor actor) {
        accountGuard(actor, !id.equals(actor.id()));
        var row = account(id, version);
        if (users.update(
                        Wrappers.<UserEntity>lambdaUpdate()
                                .eq(UserEntity::getId, id)
                                .eq(UserEntity::getVersion, version)
                                .set(UserEntity::getAuthVersion, row.getAuthVersion() + 1)
                                .set(UserEntity::getVersion, version + 1))
                != 1) throw DomainException.conflict();
        audit(null, actor, "ACCOUNT_SESSIONS_REVOKED", id, "撤销账号全部既有登录会话");
        return user(users.selectById(id));
    }

    @Override
    public PageSlice<AuditEvent> platformAudit(int page, int size) {
        var result =
                audits.selectPage(
                        new Page<>(page, size),
                        Wrappers.<AuditEntity>lambdaQuery()
                                .isNull(AuditEntity::getWorkspaceId)
                                .orderByDesc(AuditEntity::getOccurredAt)
                                .orderByAsc(AuditEntity::getId));
        return new PageSlice<>(
                result.getRecords().stream()
                        .map(
                                a ->
                                        new AuditEvent(
                                                a.getId(),
                                                a.getWorkspaceId(),
                                                a.getActorId(),
                                                a.getActorName(),
                                                a.getAction(),
                                                a.getTargetId(),
                                                a.getSummary(),
                                                a.getOccurredAt()))
                        .toList(),
                result.getTotal(),
                page,
                size);
    }

    @Db("catalogx")
    private UserMapper users;

    @Db("catalogx")
    private WorkspaceMapper workspaces;

    @Db("catalogx")
    private MembershipMapper memberships;

    @Db("catalogx")
    private AssetMapper assets;

    @Db("catalogx")
    private AuditMapper audits;

    @Inject private WorkspaceWriteAccess writeAccess;

    @Override
    public Optional<UserAccount> userByUsername(String username) {
        return Optional.ofNullable(
                        users.selectOne(
                                Wrappers.<UserEntity>lambdaQuery()
                                        .eq(UserEntity::getUsername, username)))
                .map(MybatisCatalogRepository::user);
    }

    @Override
    public Optional<UserAccount> userById(String id) {
        return Optional.ofNullable(users.selectById(id)).map(MybatisCatalogRepository::user);
    }

    @Override
    public PageSlice<UserAccount> users(String search, int page, int size) {
        var query = Wrappers.<UserEntity>lambdaQuery().orderByAsc(UserEntity::getUsername);
        if (!search.isBlank())
            query.and(
                    q ->
                            q.like(UserEntity::getUsername, search)
                                    .or()
                                    .like(UserEntity::getDisplayName, search));
        var result = users.selectPage(new Page<>(page, size), query);
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisCatalogRepository::user).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public long userCount() {
        return users.selectCount(null);
    }

    @Override
    @Transaction
    public void bootstrap(UserAccount owner, Workspace workspace) {
        users.insert(entity(owner));
        WorkspaceEntity item = new WorkspaceEntity();
        item.setId(workspace.id());
        item.setSlug(workspace.slug());
        item.setName(workspace.name());
        workspaces.insert(item);
        memberships.put(uuid(), workspace.id(), owner.id(), Workspace.Role.OWNER.name());
        audit(workspace.id(), Actor.from(owner), "PLATFORM_INITIALIZED", workspace.id(), "初始化工作空间");
    }

    @Override
    @Transaction
    public void createUser(UserAccount user, Actor actor) {
        accountGuard(actor, true);
        guarded(
                () -> {
                    users.insert(entity(user));
                    return null;
                });
        audit(null, actor, "USER_CREATED", user.id(), "创建账号 " + user.username());
    }

    @Override
    public List<Workspace> workspaces(String userId) {
        var memberRows =
                memberships.selectList(
                        Wrappers.<MembershipEntity>lambdaQuery()
                                .eq(MembershipEntity::getUserId, userId));
        if (memberRows.isEmpty()) return List.of();
        Map<String, String> roles =
                memberRows.stream()
                        .collect(
                                Collectors.toMap(
                                        MembershipEntity::getWorkspaceId,
                                        MembershipEntity::getRole));
        return workspaces
                .selectList(
                        Wrappers.<WorkspaceEntity>lambdaQuery()
                                .in(WorkspaceEntity::getId, roles.keySet())
                                .orderByAsc(WorkspaceEntity::getName))
                .stream()
                .map(
                        w ->
                                new Workspace(
                                        w.getId(),
                                        w.getSlug(),
                                        w.getName(),
                                        Workspace.Role.valueOf(roles.get(w.getId()))))
                .toList();
    }

    @Override
    public Optional<Workspace.Role> role(String workspaceId, String userId) {
        return Optional.ofNullable(
                        memberships.selectOne(
                                Wrappers.<MembershipEntity>lambdaQuery()
                                        .eq(MembershipEntity::getWorkspaceId, workspaceId)
                                        .eq(MembershipEntity::getUserId, userId)))
                .map(m -> Workspace.Role.valueOf(m.getRole()));
    }

    @Override
    @Transaction
    public Workspace createWorkspace(String slug, String name, Actor actor) {
        if (accountGuard(actor, false).getMustChangePassword()) throw DomainException.denied();
        WorkspaceEntity item = new WorkspaceEntity();
        item.setId(uuid());
        item.setSlug(slug);
        item.setName(name);
        guarded(
                () -> {
                    workspaces.insert(item);
                    return null;
                });
        memberships.put(uuid(), item.getId(), actor.id(), Workspace.Role.OWNER.name());
        audit(item.getId(), actor, "WORKSPACE_CREATED", item.getId(), "创建工作空间 " + name);
        return new Workspace(item.getId(), slug, name, Workspace.Role.OWNER);
    }

    @Override
    @Transaction
    public void setMembership(String workspaceId, String userId, Workspace.Role role, Actor actor) {
        writeAccess.requireOwner(workspaceId, actor);
        if (memberships.put(uuid(), workspaceId, userId, role.name()) != 1)
            throw DomainException.conflict();
        audit(workspaceId, actor, "MEMBER_UPDATED", userId, "成员角色设为 " + role.name());
    }

    @Override
    @Transaction
    public void removeMembership(String workspaceId, String userId, Actor actor) {
        writeAccess.requireOwner(workspaceId, actor);
        int affected =
                memberships.delete(
                        Wrappers.<MembershipEntity>lambdaQuery()
                                .eq(MembershipEntity::getWorkspaceId, workspaceId)
                                .eq(MembershipEntity::getUserId, userId)
                                .ne(MembershipEntity::getRole, Workspace.Role.OWNER.name()));
        if (affected != 1) throw DomainException.missing();
        audit(workspaceId, actor, "MEMBER_REMOVED", userId, "移除工作空间成员");
    }

    @Override
    public List<Member> members(String workspaceId) {
        var rows =
                memberships.selectList(
                        Wrappers.<MembershipEntity>lambdaQuery()
                                .eq(MembershipEntity::getWorkspaceId, workspaceId));
        if (rows.isEmpty()) return List.of();
        Map<String, UserEntity> userMap =
                users.selectByIds(rows.stream().map(MembershipEntity::getUserId).toList()).stream()
                        .collect(Collectors.toMap(UserEntity::getId, Function.identity()));
        return rows.stream()
                .filter(m -> userMap.containsKey(m.getUserId()))
                .map(
                        m -> {
                            UserEntity user = userMap.get(m.getUserId());
                            return new Member(
                                    user.getId(),
                                    user.getUsername(),
                                    user.getDisplayName(),
                                    Workspace.Role.valueOf(m.getRole()));
                        })
                .sorted(java.util.Comparator.comparing(Member::username))
                .toList();
    }

    @Override
    public PageSlice<Asset> assets(String workspaceId, String search, int page, int size) {
        var query =
                Wrappers.<AssetEntity>lambdaQuery()
                        .eq(AssetEntity::getWorkspaceId, workspaceId)
                        .orderByDesc(AssetEntity::getUpdatedAt)
                        .orderByAsc(AssetEntity::getId);
        if (!search.isBlank())
            query.and(
                    q ->
                            q.like(AssetEntity::getName, search)
                                    .or()
                                    .like(AssetEntity::getQualifiedName, search));
        var result = assets.selectPage(new Page<>(page, size), query);
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisCatalogRepository::asset).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public Optional<Asset> asset(String workspaceId, String id) {
        return Optional.ofNullable(
                        assets.selectOne(
                                Wrappers.<AssetEntity>lambdaQuery()
                                        .eq(AssetEntity::getWorkspaceId, workspaceId)
                                        .eq(AssetEntity::getId, id)))
                .map(MybatisCatalogRepository::asset);
    }

    @Override
    public Optional<Asset> assetByQualifiedName(String workspaceId, String qualifiedName) {
        return Optional.ofNullable(
                        assets.selectOne(
                                Wrappers.<AssetEntity>lambdaQuery()
                                        .eq(AssetEntity::getWorkspaceId, workspaceId)
                                        .eq(AssetEntity::getQualifiedName, qualifiedName)))
                .map(MybatisCatalogRepository::asset);
    }

    @Override
    @Transaction
    public Asset createAsset(
            String workspaceId,
            String name,
            String qualifiedName,
            String kind,
            String description,
            Actor actor) {
        AssetEntity item = new AssetEntity();
        item.setId(uuid());
        item.setWorkspaceId(workspaceId);
        item.setName(name);
        item.setQualifiedName(qualifiedName);
        item.setKind(kind);
        item.setDescription(description);
        item.setSource("");
        item.setVersion(0L);
        item.setDeleted(false);
        item.setCreatedAt(now());
        item.setUpdatedAt(item.getCreatedAt());
        guarded(
                () -> {
                    assets.insert(item);
                    return null;
                });
        audit(workspaceId, actor, "ASSET_CREATED", item.getId(), "登记资产 " + name);
        return asset(item);
    }

    @Override
    @Transaction
    public Asset updateAsset(
            String workspaceId,
            String id,
            long version,
            String name,
            String description,
            Actor actor) {
        asset(workspaceId, id).orElseThrow(DomainException::missing);
        if (assets.updateMetadata(workspaceId, id, version, name, description, now()) != 1)
            throw DomainException.conflict();
        audit(workspaceId, actor, "ASSET_UPDATED", id, "更新资产 " + name);
        return asset(workspaceId, id).orElseThrow(DomainException::missing);
    }

    @Override
    @Transaction
    public void deleteAsset(String workspaceId, String id, long version, Actor actor) {
        Asset item = asset(workspaceId, id).orElseThrow(DomainException::missing);
        if (assets.delete(
                        Wrappers.<AssetEntity>lambdaQuery()
                                .eq(AssetEntity::getWorkspaceId, workspaceId)
                                .eq(AssetEntity::getId, id)
                                .eq(AssetEntity::getVersion, version))
                != 1) throw DomainException.conflict();
        audit(workspaceId, actor, "ASSET_DELETED", id, "移除资产 " + item.name());
    }

    @Override
    public PageSlice<AuditEvent> audit(String workspaceId, int page, int size) {
        var result =
                audits.selectPage(
                        new Page<>(page, size),
                        Wrappers.<AuditEntity>lambdaQuery()
                                .eq(AuditEntity::getWorkspaceId, workspaceId)
                                .orderByDesc(AuditEntity::getOccurredAt)
                                .orderByAsc(AuditEntity::getId));
        return new PageSlice<>(
                result.getRecords().stream()
                        .map(
                                a ->
                                        new AuditEvent(
                                                a.getId(),
                                                a.getWorkspaceId(),
                                                a.getActorId(),
                                                a.getActorName(),
                                                a.getAction(),
                                                a.getTargetId(),
                                                a.getSummary(),
                                                a.getOccurredAt()))
                        .toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public void recordEvent(
            String workspace, Actor actor, String action, String target, String summary) {
        audit(workspace, actor, action, target, summary);
    }

    @Override
    @Transaction
    public Asset importExternal(
            String workspace,
            String name,
            String qualifiedName,
            String description,
            String source,
            Actor actor) {
        return importTypedExternal(
                workspace, name, qualifiedName, "TABLE", description, source, actor);
    }

    @Override
    @Transaction
    public Asset importTypedExternal(
            String workspace,
            String name,
            String qualifiedName,
            String kind,
            String description,
            String source,
            Actor actor) {
        var existing =
                assets.selectOne(
                        Wrappers.<AssetEntity>lambdaQuery()
                                .eq(AssetEntity::getWorkspaceId, workspace)
                                .eq(AssetEntity::getQualifiedName, qualifiedName));
        if (existing != null) {
            if (!source.equals(existing.getSource()) || !kind.equals(existing.getKind()))
                throw DomainException.conflict();
            return asset(existing);
        }
        Asset created = createAsset(workspace, name, qualifiedName, kind, description, actor);
        assets.update(
                Wrappers.<AssetEntity>lambdaUpdate()
                        .eq(AssetEntity::getWorkspaceId, workspace)
                        .eq(AssetEntity::getId, created.id())
                        .set(AssetEntity::getSource, source));
        return asset(workspace, created.id()).orElseThrow(DomainException::missing);
    }

    private void audit(
            String workspace, Actor actor, String action, String target, String summary) {
        AuditEntity event = new AuditEntity();
        event.setId(uuid());
        event.setWorkspaceId(workspace);
        event.setActorId(actor.id());
        event.setActorName(actor.displayName());
        event.setAction(action);
        event.setTargetId(target);
        event.setSummary(summary);
        event.setOccurredAt(now());
        audits.insert(event);
    }

    private static UserEntity entity(UserAccount user) {
        UserEntity row = new UserEntity();
        row.setId(user.id());
        row.setUsername(user.username());
        row.setDisplayName(user.displayName());
        row.setPasswordHash(user.passwordHash());
        row.setAuthenticationType(user.authenticationType());
        row.setEnabled(user.enabled());
        row.setAdministrator(user.administrator());
        row.setVersion(user.version());
        row.setAuthVersion(user.authVersion());
        row.setMustChangePassword(user.mustChangePassword());
        return row;
    }

    private static UserAccount user(UserEntity row) {
        return new UserAccount(
                row.getId(),
                row.getUsername(),
                row.getDisplayName(),
                row.getPasswordHash(),
                row.getEnabled(),
                row.getAdministrator(),
                row.getVersion(),
                row.getAuthVersion(),
                row.getMustChangePassword(),
                row.getAuthenticationType());
    }

    private static Asset asset(AssetEntity row) {
        return new Asset(
                row.getId(),
                row.getWorkspaceId(),
                row.getName(),
                row.getQualifiedName(),
                row.getKind(),
                row.getDescription(),
                row.getSource(),
                row.getVersion(),
                row.getCreatedAt(),
                row.getUpdatedAt());
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static String uuid() {
        return UUID.randomUUID().toString();
    }

    private static <T> T guarded(Supplier<T> operation) {
        try {
            return operation.get();
        } catch (RuntimeException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof SQLException sql && "23505".equals(sql.getSQLState()))
                    throw DomainException.conflict();
            }
            throw error;
        }
    }
}

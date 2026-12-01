package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import io.catalogx.core.*;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.connections.ConnectionRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.util.*;

@Component
public class MybatisConnectionRepository implements ConnectionRepository {
    @Db("catalogx")
    private ConnectionMapper connections;

    @Db("catalogx")
    private WorkspaceMapper workspaces;

    @Db("catalogx")
    private ExecutionProfileMapper profiles;

    @Db("catalogx")
    private ScanSettingsMapper scans;

    @Inject private CatalogRepository audit;

    @Inject private WorkspaceWriteAccess writeAccess;

    @Override
    public PageSlice<Connection> list(String workspace, int page, int size) {
        var result =
                connections.selectPage(
                        new Page<>(page, size),
                        Wrappers.<ConnectionEntity>lambdaQuery()
                                .eq(ConnectionEntity::getWorkspaceId, workspace)
                                .orderByAsc(ConnectionEntity::getName)
                                .orderByAsc(ConnectionEntity::getId));
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisConnectionRepository::connection).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public Optional<Stored> find(String workspace, String id) {
        return Optional.ofNullable(
                        connections.selectOne(
                                Wrappers.<ConnectionEntity>lambdaQuery()
                                        .eq(ConnectionEntity::getWorkspaceId, workspace)
                                        .eq(ConnectionEntity::getId, id)))
                .map(e -> new Stored(connection(e), e.getEncryptedCredential()));
    }

    @Override
    @Transaction
    public Connection save(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String name,
            String provider,
            String endpoint,
            String auxiliary,
            String scopeMetalake,
            String scopeCatalog,
            boolean enabled,
            String encrypted,
            boolean replace,
            long revision) {
        writeAccess.requireAdministratorOwner(workspace, actor);
        if (workspaces.selectOne(
                        Wrappers.<WorkspaceEntity>lambdaQuery()
                                .eq(WorkspaceEntity::getId, workspace)
                                .last("FOR UPDATE"))
                == null) throw DomainException.missing();
        var item =
                version == null
                        ? new ConnectionEntity()
                        : connections.selectOne(
                                Wrappers.<ConnectionEntity>lambdaQuery()
                                        .eq(ConnectionEntity::getWorkspaceId, workspace)
                                        .eq(ConnectionEntity::getId, id));
        if (item == null) throw DomainException.missing();
        if (version == null) {
            if (connections.selectCount(
                            Wrappers.<ConnectionEntity>lambdaQuery()
                                    .eq(ConnectionEntity::getWorkspaceId, workspace))
                    >= 100) throw DomainException.invalid("每空间最多保存 100 个连接");
            item.setId(id);
            item.setWorkspaceId(workspace);
            item.setEncryptedCredential(encrypted);
            item.setDeleted(false);
            item.setVersion(0L);
            item.setCredentialRevision(revision);
        } else {
            if (item.getVersion().longValue() != version.longValue())
                throw DomainException.conflict();
            item.setVersion(version + 1);
            if (replace) {
                item.setEncryptedCredential(encrypted);
                item.setCredentialRevision(revision);
            }
        }
        item.setScopeMetalake(scopeMetalake);
        item.setScopeCatalog(scopeCatalog);
        item.setName(name);
        item.setProvider(provider);
        item.setEndpoint(endpoint);
        item.setAuxiliaryEndpoint(auxiliary);
        item.setEnabled(enabled);
        try {
            if (version == null) connections.insert(item);
            else if (connections.update(
                            item,
                            Wrappers.<ConnectionEntity>lambdaUpdate()
                                    .eq(ConnectionEntity::getWorkspaceId, workspace)
                                    .eq(ConnectionEntity::getId, id)
                                    .eq(ConnectionEntity::getVersion, version))
                    != 1) throw DomainException.conflict();
        } catch (RuntimeException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause())
                if (cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
                    throw DomainException.conflict();
            throw error;
        }
        audit.recordEvent(
                workspace,
                actor,
                version == null ? "CONNECTION_CREATED" : "CONNECTION_UPDATED",
                id,
                replace ? "保存连接并轮换凭据" : "保存连接配置");
        return connection(item);
    }

    @Override
    @Transaction
    public void delete(String workspace, Actor actor, String id, long version) {
        writeAccess.requireAdministratorOwner(workspace, actor);
        var stored = find(workspace, id).orElseThrow(DomainException::missing);
        if (profiles.selectCount(
                                Wrappers.<ExecutionProfileEntity>lambdaQuery()
                                        .eq(ExecutionProfileEntity::getWorkspaceId, workspace)
                                        .ne(ExecutionProfileEntity::getState, "REVOKED")
                                        .and(
                                                w ->
                                                        w.eq(
                                                                        ExecutionProfileEntity
                                                                                ::getCatalogConnectionId,
                                                                        id)
                                                                .or()
                                                                .eq(
                                                                        ExecutionProfileEntity
                                                                                ::getQueryConnectionId,
                                                                        id)))
                        > 0
                || scans.selectCount(
                                Wrappers.<ScanSettingsEntity>lambdaQuery()
                                        .eq(ScanSettingsEntity::getWorkspaceId, workspace)
                                        .eq(ScanSettingsEntity::getConnectionId, id)
                                        .apply(
                                                "EXISTS(SELECT 1 FROM cx_sync_task t WHERE"
                                                        + " t.id=cx_scan_settings.id AND"
                                                        + " t.workspace_id={0} AND NOT t.deleted)",
                                                workspace))
                        > 0)
            throw new DomainException(409, "CONNECTION_IN_USE", "请先撤销执行配置并删除引用此连接的同步任务");
        if (connections.update(
                        Wrappers.<ConnectionEntity>lambdaUpdate()
                                .eq(ConnectionEntity::getWorkspaceId, workspace)
                                .eq(ConnectionEntity::getId, id)
                                .eq(ConnectionEntity::getVersion, version)
                                .set(ConnectionEntity::getEncryptedCredential, "")
                                .set(
                                        ConnectionEntity::getCredentialRevision,
                                        stored.connection().credentialRevision() + 1)
                                .set(ConnectionEntity::getVersion, version + 1)
                                .set(ConnectionEntity::getDeleted, true))
                != 1) throw DomainException.conflict();
        audit.recordEvent(workspace, actor, "CONNECTION_DELETED", id, "删除连接配置");
    }

    private static Connection connection(ConnectionEntity e) {
        return new Connection(
                e.getId(),
                e.getWorkspaceId(),
                e.getName(),
                e.getProvider(),
                e.getEndpoint(),
                e.getAuxiliaryEndpoint(),
                e.getScopeMetalake(),
                e.getScopeCatalog(),
                e.getEnabled(),
                !e.getEncryptedCredential().isEmpty(),
                e.getCredentialRevision(),
                e.getVersion());
    }
}

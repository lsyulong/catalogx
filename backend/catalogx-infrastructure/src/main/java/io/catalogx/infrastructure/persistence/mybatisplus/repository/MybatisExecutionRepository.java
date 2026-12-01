package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import io.catalogx.core.*;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.execution.ExecutionRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.OffsetDateTime;
import java.util.*;

@Component
public class MybatisExecutionRepository implements ExecutionRepository {
    @Db("catalogx")
    private ExecutionProfileMapper profiles;

    @Db("catalogx")
    private ExecutionRunMapper runs;

    @Override
    public String resultManifestSha256(String workspace, String id) {
        String value = runs.resultManifestSha256(workspace, id);
        if (value == null) throw DomainException.missing();
        return value;
    }

    @Db("catalogx")
    private UserMapper users;

    @Db("catalogx")
    private ConnectionMapper connections;

    @Inject private CatalogRepository audit;

    @Inject private WorkspaceWriteAccess writeAccess;

    @Override
    public PageSlice<Profile> profiles(String workspace, int page, int size) {
        var r =
                profiles.selectPage(
                        new Page<>(page, size),
                        Wrappers.<ExecutionProfileEntity>lambdaQuery()
                                .eq(ExecutionProfileEntity::getWorkspaceId, workspace)
                                .orderByAsc(ExecutionProfileEntity::getName)
                                .orderByAsc(ExecutionProfileEntity::getId));
        return new PageSlice<>(
                r.getRecords().stream().map(MybatisExecutionRepository::profile).toList(),
                r.getTotal(),
                page,
                size);
    }

    @Override
    public Optional<Profile> profile(String workspace, String id) {
        return Optional.ofNullable(
                        profiles.selectOne(
                                Wrappers.<ExecutionProfileEntity>lambdaQuery()
                                        .eq(ExecutionProfileEntity::getWorkspaceId, workspace)
                                        .eq(ExecutionProfileEntity::getId, id)))
                .map(MybatisExecutionRepository::profile);
    }

    private void connection(String workspace, String id, long revision) {
        var row =
                connections.selectOne(
                        Wrappers.<ConnectionEntity>lambdaQuery()
                                .eq(ConnectionEntity::getWorkspaceId, workspace)
                                .eq(ConnectionEntity::getId, id)
                                .eq(ConnectionEntity::getVersion, revision)
                                .eq(ConnectionEntity::getEnabled, true)
                                .last("FOR SHARE"));
        if (row == null) throw DomainException.conflict();
    }

    @Override
    @Transaction
    public Profile createProfile(Profile input, Actor actor) {
        writeAccess.requireAdministratorOwner(input.workspaceId(), actor);
        connection(input.workspaceId(), input.catalogConnectionId(), input.catalogRevision());
        connection(input.workspaceId(), input.queryConnectionId(), input.queryRevision());
        if (profiles.selectCount(
                        Wrappers.<ExecutionProfileEntity>lambdaQuery()
                                .eq(ExecutionProfileEntity::getWorkspaceId, input.workspaceId())
                                .ne(ExecutionProfileEntity::getState, "REVOKED"))
                >= 100) throw DomainException.invalid("每空间最多 100 个执行配置");
        var row = new ExecutionProfileEntity();
        row.setId(input.id());
        row.setWorkspaceId(input.workspaceId());
        row.setName(input.name());
        row.setCatalogConnectionId(input.catalogConnectionId());
        row.setQueryConnectionId(input.queryConnectionId());
        row.setMetalake(input.metalake());
        row.setCatalog(input.catalog());
        row.setQueryCatalog(input.queryCatalog());
        row.setPlan(input.plan());
        row.setState("DRAFT");
        row.setMessage("");
        row.setVersion(0L);
        row.setCatalogRevision(input.catalogRevision());
        row.setQueryRevision(input.queryRevision());
        row.setMemberSqlEnabled(false);
        row.setSourceProvider(input.sourceProvider());
        row.setSourceSchema(input.sourceSchema());
        try {
            profiles.insert(row);
        } catch (RuntimeException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause())
                if (cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
                    throw DomainException.conflict();
            throw error;
        }
        audit.recordEvent(
                input.workspaceId(), actor, "EXECUTION_PROFILE_CREATED", input.id(), "生成只读会话挂载计划");
        return profile(row);
    }

    @Override
    @Transaction
    public Profile transitionProfile(
            String workspace,
            String id,
            Actor actor,
            long version,
            String from,
            String to,
            String message) {
        writeAccess.requireAdministratorOwner(workspace, actor);
        if (profiles.update(
                        Wrappers.<ExecutionProfileEntity>lambdaUpdate()
                                .eq(ExecutionProfileEntity::getWorkspaceId, workspace)
                                .eq(ExecutionProfileEntity::getId, id)
                                .eq(ExecutionProfileEntity::getVersion, version)
                                .eq(ExecutionProfileEntity::getState, from)
                                .set(ExecutionProfileEntity::getState, to)
                                .set(ExecutionProfileEntity::getMessage, message)
                                .set(ExecutionProfileEntity::getUpdatedAt, OffsetDateTime.now())
                                .set(ExecutionProfileEntity::getVersion, version + 1))
                != 1) throw DomainException.conflict();
        audit.recordEvent(workspace, actor, "EXECUTION_PROFILE_" + to, id, "更新执行配置状态");
        return profile(workspace, id).orElseThrow(DomainException::missing);
    }

    @Override
    @Transaction
    public void begin(Run input, Actor actor, int capacity) {
        begin(input, actor, capacity, null);
    }

    @Override
    @Transaction
    public void begin(Run input, Actor actor, int capacity, SemanticSource evidence) {
        writeAccess.requireAdministratorOwner(input.workspaceId(), actor);
        var profile =
                profile(input.workspaceId(), input.profileId())
                        .orElseThrow(DomainException::missing);
        if (!profile.state().equals("READY") || profile.version() != input.profileVersion())
            throw DomainException.conflict();
        connection(input.workspaceId(), profile.catalogConnectionId(), profile.catalogRevision());
        connection(input.workspaceId(), profile.queryConnectionId(), profile.queryRevision());
        for (var mount : input.additionalProfiles()) {
            var related =
                    profile(input.workspaceId(), mount.id()).orElseThrow(DomainException::missing);
            if (!related.state().equals("READY")
                    || related.version() != mount.version()
                    || !related.queryConnectionId().equals(profile.queryConnectionId())
                    || related.queryRevision() != profile.queryRevision())
                throw DomainException.conflict();
            connection(
                    input.workspaceId(), related.catalogConnectionId(), related.catalogRevision());
        }
        runs.lockResultCapacity();
        if (runs.selectCount(
                        Wrappers.<ExecutionRunEntity>lambdaQuery()
                                .and(
                                        w ->
                                                w.in(
                                                                ExecutionRunEntity::getState,
                                                                List.of("QUEUED", "RUNNING"))
                                                        .or()
                                                        .eq(
                                                                ExecutionRunEntity::getState,
                                                                "SUCCEEDED")
                                                        .gt(
                                                                ExecutionRunEntity::getExpiresAt,
                                                                OffsetDateTime.now())))
                >= capacity) throw new DomainException(429, "RESULT_CAPACITY", "持久结果容量已满，请清理或等待过期");
        var row = new ExecutionRunEntity();
        row.setId(input.id());
        row.setWorkspaceId(input.workspaceId());
        row.setActorId(actor.id());
        row.setProfileId(input.profileId());
        row.setProfileVersion(input.profileVersion());
        row.setAuthVersion(input.authVersion());
        row.setSql(input.sql());
        row.setMode(input.mode());
        row.setState("QUEUED");
        row.setMessage("");
        row.setCreatedAt(input.createdAt());
        row.setRowCount(0L);
        row.setByteCount(0L);
        row.setMaxRows(input.maxRows());
        row.setTruncated(false);
        row.setSha256("");
        row.setIntegrityManifestSha256("");
        row.setVersion(0L);
        row.setAdditionalProfileRevisions(
                input.additionalProfiles().stream()
                        .map(mount -> Checks.id(mount.id()) + ":" + mount.version())
                        .collect(java.util.stream.Collectors.joining(",")));
        if (evidence != null) {
            row.setSemanticModel(evidence.model());
            row.setSemanticMetric(evidence.metric());
            row.setSemanticSource(evidence.source());
            row.setSemanticAssetId(evidence.assetId());
            row.setSemanticFingerprint(evidence.fingerprint());
            row.setSemanticDefinitionHash(evidence.definitionHash());
            row.setSemanticExpression(evidence.expression());
            row.setSemanticScope(evidence.scope());
            row.setSemanticSubset(evidence.subset());
        }
        try {
            runs.insert(row);
        } catch (RuntimeException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause())
                if (cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
                    throw new DomainException(429, "SESSION_BUSY", "此账号在空间内已有排队或执行任务");
            throw error;
        }
        audit.recordEvent(
                input.workspaceId(),
                actor,
                "MANAGED_QUERY_QUEUED",
                input.id(),
                input.mode().equals("EXPORT") ? "提交异步结果导出" : "提交配置化预览查询");
        if (evidence != null)
            audit.recordEvent(
                    input.workspaceId(),
                    actor,
                    "SEMANTIC_QUERY_QUEUED",
                    input.id(),
                    "提交语义指标查询并记录输入来源");
    }

    @Override
    public boolean canContinue(Run run) {
        var mounts = new ArrayList<ProfileRevision>(run.additionalProfiles().size() + 1);
        mounts.add(new ProfileRevision(run.profileId(), run.profileVersion()));
        mounts.addAll(run.additionalProfiles());
        return runs.currentAuthority(
                run.workspaceId(), run.actorId(), run.authVersion(), mounts, mounts.size());
    }

    @Override
    @Transaction
    public boolean start(String workspace, String id, Actor actor) {
        boolean changed =
                runs.update(
                                Wrappers.<ExecutionRunEntity>lambdaUpdate()
                                        .eq(ExecutionRunEntity::getWorkspaceId, workspace)
                                        .eq(ExecutionRunEntity::getId, id)
                                        .eq(ExecutionRunEntity::getActorId, actor.id())
                                        .eq(ExecutionRunEntity::getState, "QUEUED")
                                        .set(ExecutionRunEntity::getState, "RUNNING")
                                        .setSql("version=version+1"))
                        == 1;
        if (changed) audit.recordEvent(workspace, actor, "MANAGED_QUERY_RUNNING", id, "执行器领取查询任务");
        return changed;
    }

    @Override
    public Optional<Run> run(String workspace, String id, String actor) {
        return Optional.ofNullable(
                        runs.selectOne(
                                Wrappers.<ExecutionRunEntity>lambdaQuery()
                                        .eq(ExecutionRunEntity::getWorkspaceId, workspace)
                                        .eq(ExecutionRunEntity::getId, id)
                                        .eq(ExecutionRunEntity::getActorId, actor)))
                .map(MybatisExecutionRepository::run);
    }

    @Override
    public Optional<SemanticSource> semanticSource(String workspace, String id, String actor) {
        return Optional.ofNullable(
                        runs.selectOne(
                                Wrappers.<ExecutionRunEntity>lambdaQuery()
                                        .eq(ExecutionRunEntity::getWorkspaceId, workspace)
                                        .eq(ExecutionRunEntity::getId, id)
                                        .eq(ExecutionRunEntity::getActorId, actor)
                                        .isNotNull(ExecutionRunEntity::getSemanticFingerprint)
                                        .select(
                                                ExecutionRunEntity::getSemanticModel,
                                                ExecutionRunEntity::getSemanticMetric,
                                                ExecutionRunEntity::getSemanticSource,
                                                ExecutionRunEntity::getSemanticAssetId,
                                                ExecutionRunEntity::getSemanticFingerprint,
                                                ExecutionRunEntity::getSemanticDefinitionHash,
                                                ExecutionRunEntity::getSemanticExpression,
                                                ExecutionRunEntity::getSemanticScope,
                                                ExecutionRunEntity::getSemanticSubset)))
                .map(
                        row ->
                                new SemanticSource(
                                        row.getSemanticModel(),
                                        row.getSemanticMetric(),
                                        row.getSemanticSource(),
                                        row.getSemanticAssetId(),
                                        row.getSemanticFingerprint(),
                                        row.getSemanticDefinitionHash(),
                                        row.getSemanticExpression(),
                                        row.getSemanticScope(),
                                        row.getSemanticSubset()));
    }

    @Override
    public PageSlice<Run> runs(String workspace, String actor, int page, int size) {
        return runs(workspace, actor, page, size, null, null);
    }

    @Override
    public PageSlice<Run> runs(
            String workspace,
            String actor,
            int page,
            int size,
            String state,
            OffsetDateTime since) {
        var r =
                runs.selectPage(
                        new Page<>(page, size),
                        Wrappers.<ExecutionRunEntity>lambdaQuery()
                                .eq(ExecutionRunEntity::getWorkspaceId, workspace)
                                .eq(ExecutionRunEntity::getActorId, actor)
                                .eq(state != null, ExecutionRunEntity::getState, state)
                                .ge(since != null, ExecutionRunEntity::getCreatedAt, since)
                                .orderByDesc(ExecutionRunEntity::getCreatedAt)
                                .orderByAsc(ExecutionRunEntity::getId));
        return new PageSlice<>(
                r.getRecords().stream().map(MybatisExecutionRepository::run).toList(),
                r.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public boolean finish(
            String workspace,
            String id,
            Actor actor,
            String state,
            String message,
            long rows,
            long bytes,
            boolean truncated,
            String sha,
            OffsetDateTime expiry) {
        return finish(
                workspace, id, actor, state, message, rows, bytes, truncated, sha, "", expiry);
    }

    @Override
    @Transaction
    public boolean finish(
            String workspace,
            String id,
            Actor actor,
            String state,
            String message,
            long rows,
            long bytes,
            boolean truncated,
            String sha,
            String integrityManifestSha,
            OffsetDateTime expiry) {
        var q =
                Wrappers.<ExecutionRunEntity>lambdaUpdate()
                        .eq(ExecutionRunEntity::getWorkspaceId, workspace)
                        .eq(ExecutionRunEntity::getId, id)
                        .eq(ExecutionRunEntity::getActorId, actor.id())
                        .in(ExecutionRunEntity::getState, List.of("QUEUED", "RUNNING"))
                        .set(ExecutionRunEntity::getState, state)
                        .set(ExecutionRunEntity::getMessage, message)
                        .set(ExecutionRunEntity::getRowCount, rows)
                        .set(ExecutionRunEntity::getByteCount, bytes)
                        .set(ExecutionRunEntity::getTruncated, truncated)
                        .set(ExecutionRunEntity::getSha256, sha)
                        .set(ExecutionRunEntity::getIntegrityManifestSha256, integrityManifestSha)
                        .set(ExecutionRunEntity::getExpiresAt, expiry)
                        .set(ExecutionRunEntity::getFinishedAt, OffsetDateTime.now())
                        .setSql("version=version+1");
        boolean changed = runs.update(q) == 1;
        if (changed)
            audit.recordEvent(workspace, actor, "MANAGED_QUERY_" + state, id, "记录任务状态与结果清单");
        return changed;
    }

    @Override
    @Transaction
    public boolean cancel(String workspace, String id, Actor actor) {
        writeAccess.requireAdministratorOwner(workspace, actor);
        return finish(workspace, id, actor, "CANCELLED", "已取消客户端执行请求", 0, 0, false, "", null);
    }

    @Override
    @Transaction
    public void recover() {
        var pending =
                runs.selectList(
                        Wrappers.<ExecutionRunEntity>lambdaQuery()
                                .in(ExecutionRunEntity::getState, List.of("QUEUED", "RUNNING")));
        for (var row : pending) {
            var user = users.selectById(row.getActorId());
            if (user != null)
                finish(
                        row.getWorkspaceId(),
                        row.getId(),
                        new Actor(user.getId(), user.getDisplayName(), user.getAdministrator()),
                        "INTERRUPTED",
                        "执行进程重启，请重新提交",
                        0,
                        0,
                        false,
                        "",
                        null);
        }
        for (var row :
                profiles.selectList(
                        Wrappers.<ExecutionProfileEntity>lambdaQuery()
                                .eq(ExecutionProfileEntity::getState, "APPLYING"))) {
            profiles.update(
                    Wrappers.<ExecutionProfileEntity>lambdaUpdate()
                            .eq(ExecutionProfileEntity::getId, row.getId())
                            .eq(ExecutionProfileEntity::getWorkspaceId, row.getWorkspaceId())
                            .eq(ExecutionProfileEntity::getVersion, row.getVersion())
                            .eq(ExecutionProfileEntity::getState, "APPLYING")
                            .set(ExecutionProfileEntity::getState, "UNKNOWN")
                            .set(ExecutionProfileEntity::getMessage, "上次验证中断，需人工重新核对")
                            .setSql("version=version+1"));
        }
    }

    @Override
    public List<Run> expired(int limit) {
        return runs
                .selectList(
                        Wrappers.<ExecutionRunEntity>lambdaQuery()
                                .eq(ExecutionRunEntity::getState, "SUCCEEDED")
                                .lt(ExecutionRunEntity::getExpiresAt, OffsetDateTime.now())
                                .orderByAsc(ExecutionRunEntity::getExpiresAt)
                                .last("LIMIT " + Math.max(1, Math.min(limit, 100))))
                .stream()
                .map(MybatisExecutionRepository::run)
                .toList();
    }

    @Override
    @Transaction
    public void expire(String workspace, String id) {
        var row =
                runs.selectOne(
                        Wrappers.<ExecutionRunEntity>lambdaQuery()
                                .eq(ExecutionRunEntity::getWorkspaceId, workspace)
                                .eq(ExecutionRunEntity::getId, id));
        if (row == null) return;
        if (runs.update(
                        Wrappers.<ExecutionRunEntity>lambdaUpdate()
                                .eq(ExecutionRunEntity::getWorkspaceId, workspace)
                                .eq(ExecutionRunEntity::getId, id)
                                .eq(ExecutionRunEntity::getVersion, row.getVersion())
                                .eq(ExecutionRunEntity::getState, "SUCCEEDED")
                                .lt(ExecutionRunEntity::getExpiresAt, OffsetDateTime.now())
                                .set(ExecutionRunEntity::getState, "EXPIRED")
                                .setSql("version=version+1"))
                == 1) {
            var user = users.selectById(row.getActorId());
            audit.recordEvent(
                    workspace,
                    new Actor(user.getId(), user.getDisplayName(), user.getAdministrator()),
                    "RESULT_EXPIRED",
                    id,
                    "结果保留期结束，清理结果文件");
        }
    }

    private static Profile profile(ExecutionProfileEntity e) {
        return new Profile(
                e.getId(),
                e.getWorkspaceId(),
                e.getName(),
                e.getCatalogConnectionId(),
                e.getQueryConnectionId(),
                e.getMetalake(),
                e.getCatalog(),
                e.getQueryCatalog(),
                e.getPlan(),
                e.getState(),
                e.getMessage(),
                e.getVersion(),
                e.getCatalogRevision(),
                e.getQueryRevision(),
                false,
                e.getSourceProvider(),
                e.getSourceSchema());
    }

    private static Run run(ExecutionRunEntity e) {
        return new Run(
                e.getId(),
                e.getWorkspaceId(),
                e.getActorId(),
                e.getProfileId(),
                e.getProfileVersion(),
                e.getAuthVersion(),
                e.getSql(),
                e.getMode(),
                e.getState(),
                e.getMessage(),
                e.getCreatedAt(),
                e.getFinishedAt() == null ? "" : e.getFinishedAt().toString(),
                e.getExpiresAt() == null ? "" : e.getExpiresAt().toString(),
                e.getRowCount(),
                e.getByteCount(),
                e.getMaxRows(),
                e.getTruncated(),
                e.getSha256(),
                e.getVersion(),
                e.getState().equals("SUCCEEDED")
                        && e.getExpiresAt() != null
                        && e.getExpiresAt().isAfter(OffsetDateTime.now()),
                decodeMounts(e.getAdditionalProfileRevisions()));
    }

    private static List<ProfileRevision> decodeMounts(String encoded) {
        if (encoded == null || encoded.isEmpty()) return List.of();
        return Arrays.stream(encoded.split(","))
                .map(
                        item -> {
                            String[] parts = item.split(":", 2);
                            return new ProfileRevision(
                                    Checks.id(parts[0]), Long.parseLong(parts[1]));
                        })
                .toList();
    }
}

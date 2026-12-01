package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import io.catalogx.core.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.sync.*;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.OffsetDateTime;
import java.util.*;

@Component
public class MybatisStagedSyncRepository implements StagedSyncRepository {
    @Db("catalogx")
    private ScanSettingsMapper settings;

    @Db("catalogx")
    private ScanCheckpointMapper checkpoints;

    @Db("catalogx")
    private ScanObjectMapper objects;

    @Db("catalogx")
    private SyncRunMapper runs;

    @Db("catalogx")
    private SyncTaskMapper tasks;

    @Db("catalogx")
    private SyncChangeMapper changes;

    @Db("catalogx")
    private StageOperationsMapper operations;

    @Db("catalogx")
    private ConnectionMapper connections;

    @Db("catalogx")
    private WorkspaceMapper workspaces;

    @Inject("${catalogx.sync.stageCapacity:1000000}")
    private int stageCapacity;

    @org.noear.solon.annotation.Init
    public void validateBudget() {
        if (stageCapacity < 1000 || stageCapacity > 10000000)
            throw new IllegalArgumentException("Invalid staged object capacity");
    }

    @Inject private CatalogRepository catalog;
    @Inject private SyncRepository sync;

    @Inject private WorkspaceWriteAccess writeAccess;

    @Override
    public Optional<Settings> settings(String workspace, String task) {
        return Optional.ofNullable(
                        settings.selectOne(
                                Wrappers.<ScanSettingsEntity>lambdaQuery()
                                        .eq(ScanSettingsEntity::getWorkspaceId, workspace)
                                        .eq(ScanSettingsEntity::getId, task)))
                .map(
                        e ->
                                new Settings(
                                        e.getId(),
                                        e.getConnectionId(),
                                        e.getMaxObjects(),
                                        e.getTimeoutSeconds(),
                                        e.getVersion()));
    }

    @Override
    @Transaction
    public Settings settings(
            String workspace,
            Actor actor,
            String task,
            String connection,
            int maxObjects,
            int seconds,
            long version) {
        writeAccess.requireAdministratorOwner(workspace, actor);
        var t =
                tasks.selectOne(
                        Wrappers.<SyncTaskEntity>lambdaQuery()
                                .eq(SyncTaskEntity::getWorkspaceId, workspace)
                                .eq(SyncTaskEntity::getId, task)
                                .last("FOR UPDATE"));
        if (t == null) throw DomainException.missing();
        if (runs.selectCount(
                        Wrappers.<SyncRunEntity>lambdaQuery()
                                .eq(SyncRunEntity::getWorkspaceId, workspace)
                                .eq(SyncRunEntity::getTaskId, task)
                                .in(SyncRunEntity::getState, List.of("SCANNING", "READY")))
                > 0) throw DomainException.conflict();
        var c =
                connections.selectOne(
                        Wrappers.<ConnectionEntity>lambdaQuery()
                                .eq(ConnectionEntity::getWorkspaceId, workspace)
                                .eq(ConnectionEntity::getId, connection)
                                .eq(ConnectionEntity::getEnabled, true)
                                .eq(ConnectionEntity::getProvider, "gravitino")
                                .last("FOR SHARE"));
        if (c == null
                || !t.getMetalake().equals(c.getScopeMetalake())
                || !t.getCatalog().equals(c.getScopeCatalog())) throw DomainException.denied();
        var old = settings.selectById(task);
        if (old == null) {
            if (version != 0) throw DomainException.conflict();
            old = new ScanSettingsEntity();
            old.setId(task);
            old.setWorkspaceId(workspace);
            old.setVersion(0L);
        } else if (old.getVersion() != version) throw DomainException.conflict();
        boolean fresh = old.getVersion() == 0;
        old.setConnectionId(connection);
        old.setMaxObjects(maxObjects);
        old.setTimeoutSeconds(seconds);
        old.setVersion(version + 1);
        if (fresh) settings.insert(old);
        else if (settings.update(
                        old,
                        Wrappers.<ScanSettingsEntity>lambdaUpdate()
                                .eq(ScanSettingsEntity::getId, task)
                                .eq(ScanSettingsEntity::getWorkspaceId, workspace)
                                .eq(ScanSettingsEntity::getVersion, version))
                != 1) throw DomainException.conflict();
        catalog.recordEvent(workspace, actor, "SCAN_SETTINGS_UPDATED", task, "配置有界流式清单及扫描检查点");
        return settings(workspace, task).orElseThrow();
    }

    @Override
    public Optional<Checkpoint> checkpoint(String workspace, String run) {
        return Optional.ofNullable(
                        checkpoints.selectOne(
                                Wrappers.<ScanCheckpointEntity>lambdaQuery()
                                        .eq(ScanCheckpointEntity::getWorkspaceId, workspace)
                                        .eq(ScanCheckpointEntity::getId, run)))
                .map(MybatisStagedSyncRepository::checkpoint);
    }

    private SyncRunEntity lockRun(String workspace, String run) {
        return Optional.ofNullable(
                        runs.selectOne(
                                Wrappers.<SyncRunEntity>lambdaQuery()
                                        .eq(SyncRunEntity::getWorkspaceId, workspace)
                                        .eq(SyncRunEntity::getId, run)
                                        .last("FOR UPDATE")))
                .orElseThrow(DomainException::missing);
    }

    @Override
    @Transaction
    public Checkpoint claim(
            SyncRepository.Task task,
            SyncRepository.Run run,
            Actor actor,
            Settings input,
            long connectionVersion,
            boolean resume) {
        writeAccess.requireAdministratorOwner(task.workspaceId(), actor);
        var r = lockRun(task.workspaceId(), run.id());
        var old = checkpoints.selectById(run.id());
        if (resume) {
            if (old == null
                    || !Set.of("INTERRUPTED", "FAILED").contains(r.getState())
                    || old.getTaskVersion() != task.version()
                    || old.getSettingsVersion() != input.version()
                    || old.getConnectionVersion() != connectionVersion)
                throw DomainException.conflict();
        } else if (old != null || !r.getState().equals("SCANNING"))
            throw DomainException.conflict();
        if (old == null) {
            old = new ScanCheckpointEntity();
            old.setId(run.id());
            old.setWorkspaceId(task.workspaceId());
            old.setTaskId(task.id());
            old.setConnectionId(input.connectionId());
            old.setTaskVersion(task.version());
            old.setSettingsVersion(input.version());
            old.setConnectionVersion(connectionVersion);
            old.setMaxObjects(input.maxObjects());
            old.setTimeoutSeconds(input.timeoutSeconds());
            old.setPhase("INVENTORY");
            old.setDiscovered(0L);
            old.setProcessed(0L);
        }
        if (old.getPhase().equals("INVENTORY")) {
            old.setDiscovered(0L);
            old.setProcessed(0L);
        }
        String previousExecutor = old.getExecutor();
        old.setExecutor(UUID.randomUUID().toString());
        if (resume) {
            if (checkpoints.update(
                            old,
                            Wrappers.<ScanCheckpointEntity>lambdaUpdate()
                                    .eq(ScanCheckpointEntity::getId, run.id())
                                    .eq(ScanCheckpointEntity::getWorkspaceId, task.workspaceId())
                                    .eq(ScanCheckpointEntity::getExecutor, previousExecutor))
                    != 1) throw DomainException.conflict();
            if (old.getPhase().equals("INVENTORY")) discard(task.workspaceId(), run.id());
        } else checkpoints.insert(old);
        try {
            if (runs.update(
                            Wrappers.<SyncRunEntity>lambdaUpdate()
                                    .eq(SyncRunEntity::getWorkspaceId, task.workspaceId())
                                    .eq(SyncRunEntity::getId, run.id())
                                    .eq(SyncRunEntity::getState, r.getState())
                                    .set(SyncRunEntity::getState, "SCANNING")
                                    .set(
                                            SyncRunEntity::getLeaseUntil,
                                            OffsetDateTime.now().plusSeconds(180))
                                    .set(SyncRunEntity::getFinishedAt, null)
                                    .set(SyncRunEntity::getMessage, ""))
                    != 1) throw DomainException.conflict();
        } catch (RuntimeException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause())
                if (cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
                    throw DomainException.conflict();
            throw error;
        }
        catalog.recordEvent(
                task.workspaceId(),
                actor,
                resume ? "SYNC_SCAN_RESUMED" : "SCAN_CHECKPOINT_CLAIMED",
                run.id(),
                "领取扫描执行权并更新围栏令牌");
        return checkpoint(old);
    }

    private ScanCheckpointEntity fence(Checkpoint c) {
        var run = lockRun(c.workspaceId(), c.runId());
        var row = checkpoints.selectById(c.runId());
        if (row == null
                || !row.getWorkspaceId().equals(c.workspaceId())
                || !row.getExecutor().equals(c.executor())
                || !run.getState().equals("SCANNING")
                || !run.getLeaseUntil().isAfter(OffsetDateTime.now()))
            throw DomainException.conflict();
        return row;
    }

    @Override
    @Transaction
    public void heartbeat(Checkpoint c) {
        fence(c);
        runs.update(
                Wrappers.<SyncRunEntity>lambdaUpdate()
                        .eq(SyncRunEntity::getWorkspaceId, c.workspaceId())
                        .eq(SyncRunEntity::getId, c.runId())
                        .eq(SyncRunEntity::getState, "SCANNING")
                        .set(SyncRunEntity::getLeaseUntil, OffsetDateTime.now().plusSeconds(180)));
    }

    @Override
    @Transaction
    public void inventory(Checkpoint c, List<Identifier> names) {
        var checkpoint = fence(c);
        if (!checkpoint.getPhase().equals("INVENTORY") || names.size() > 100)
            throw DomainException.conflict();
        if (names.isEmpty()) return;
        long discovered = checkpoint.getDiscovered() + names.size();
        if (discovered > c.maxObjects()) throw DomainException.invalid("清单超过扫描对象预算");
        if (workspaces.update(
                        Wrappers.<WorkspaceEntity>lambdaUpdate()
                                .eq(WorkspaceEntity::getId, c.workspaceId())
                                .le(WorkspaceEntity::getStagedObjects, stageCapacity - names.size())
                                .setSql("staged_objects=staged_objects+" + names.size()))
                != 1) throw new DomainException(429, "SCAN_STAGE_CAPACITY", "空间扫描暂存容量已满，请清理旧运行后重试");
        var rows =
                names.stream()
                        .map(
                                name -> {
                                    var row = new ScanObjectEntity();
                                    row.setId(UUID.randomUUID().toString());
                                    row.setKind(name.kind());
                                    row.setName(name.name());
                                    return row;
                                })
                        .toList();
        try {
            if (objects.insertInventory(c.workspaceId(), c.runId(), rows) != rows.size())
                throw DomainException.conflict();
        } catch (RuntimeException error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause())
                if (cause instanceof java.sql.SQLException sql && "23505".equals(sql.getSQLState()))
                    throw DomainException.invalid("上游清单含重复标识，不能生成差异");
            throw error;
        }
        checkpoints.update(
                Wrappers.<ScanCheckpointEntity>lambdaUpdate()
                        .eq(ScanCheckpointEntity::getWorkspaceId, c.workspaceId())
                        .eq(ScanCheckpointEntity::getId, c.runId())
                        .eq(ScanCheckpointEntity::getExecutor, c.executor())
                        .set(ScanCheckpointEntity::getDiscovered, discovered));
    }

    @Override
    @Transaction
    public void inventoried(Checkpoint c) {
        var row = fence(c);
        if (!row.getPhase().equals("INVENTORY")) throw DomainException.conflict();
        phase(c, "DETAILS");
    }

    private void phase(Checkpoint c, String phase) {
        checkpoints.update(
                Wrappers.<ScanCheckpointEntity>lambdaUpdate()
                        .eq(ScanCheckpointEntity::getWorkspaceId, c.workspaceId())
                        .eq(ScanCheckpointEntity::getId, c.runId())
                        .eq(ScanCheckpointEntity::getExecutor, c.executor())
                        .set(ScanCheckpointEntity::getPhase, phase));
    }

    @Override
    public List<Identifier> pending(Checkpoint c, int limit) {
        return objects
                .selectList(
                        Wrappers.<ScanObjectEntity>lambdaQuery()
                                .eq(ScanObjectEntity::getWorkspaceId, c.workspaceId())
                                .eq(ScanObjectEntity::getRunId, c.runId())
                                .eq(ScanObjectEntity::getProcessed, false)
                                .orderByAsc(ScanObjectEntity::getKind)
                                .orderByAsc(ScanObjectEntity::getName)
                                .last("LIMIT " + Math.max(1, Math.min(limit, 100))))
                .stream()
                .map(e -> new Identifier(e.getKind(), e.getName()))
                .toList();
    }

    @Override
    @Transaction
    public void details(Checkpoint c, List<Detail> batch) {
        var checkpoint = fence(c);
        if (!checkpoint.getPhase().equals("DETAILS") || batch.size() > 100)
            throw DomainException.conflict();
        if (batch.isEmpty()) return;
        if (objects.writeDetails(c.workspaceId(), c.runId(), batch) != batch.size())
            throw DomainException.conflict();
        checkpoints.update(
                Wrappers.<ScanCheckpointEntity>lambdaUpdate()
                        .eq(ScanCheckpointEntity::getWorkspaceId, c.workspaceId())
                        .eq(ScanCheckpointEntity::getId, c.runId())
                        .eq(ScanCheckpointEntity::getExecutor, c.executor())
                        .set(
                                ScanCheckpointEntity::getProcessed,
                                checkpoint.getProcessed() + batch.size()));
    }

    @Override
    @Transaction
    public void verifyStart(Checkpoint c) {
        var row = fence(c);
        if (!Set.of("DETAILS", "VERIFY").contains(row.getPhase())
                || objects.selectCount(
                                Wrappers.<ScanObjectEntity>lambdaQuery()
                                        .eq(ScanObjectEntity::getWorkspaceId, c.workspaceId())
                                        .eq(ScanObjectEntity::getRunId, c.runId())
                                        .eq(ScanObjectEntity::getProcessed, false))
                        != 0) throw DomainException.conflict();
        objects.update(
                Wrappers.<ScanObjectEntity>lambdaUpdate()
                        .eq(ScanObjectEntity::getWorkspaceId, c.workspaceId())
                        .eq(ScanObjectEntity::getRunId, c.runId())
                        .set(ScanObjectEntity::getVerified, false));
        phase(c, "VERIFY");
    }

    @Override
    @Transaction
    public void verify(Checkpoint c, List<Identifier> names) {
        if (!fence(c).getPhase().equals("VERIFY") || names.size() > 100)
            throw DomainException.conflict();
        if (!names.isEmpty() && objects.verify(c.workspaceId(), c.runId(), names) != names.size())
            throw new DomainException(409, "SOURCE_INVENTORY_CHANGED", "上游清单变化或含重复项，请重新扫描");
    }

    @Override
    @Transaction
    public void complete(Checkpoint c, Actor actor) {
        writeAccess.requireAdministratorOwner(c.workspaceId(), actor);
        if (!fence(c).getPhase().equals("VERIFY")
                || objects.selectCount(
                                Wrappers.<ScanObjectEntity>lambdaQuery()
                                        .eq(ScanObjectEntity::getWorkspaceId, c.workspaceId())
                                        .eq(ScanObjectEntity::getRunId, c.runId())
                                        .eq(ScanObjectEntity::getVerified, false))
                        != 0)
            throw new DomainException(409, "INCOMPLETE_INVENTORY", "清单未完整核对，不生成缺失结论");
        changes.delete(
                Wrappers.<SyncChangeEntity>lambdaQuery()
                        .eq(SyncChangeEntity::getWorkspaceId, c.workspaceId())
                        .eq(SyncChangeEntity::getRunId, c.runId()));
        operations.diff(c.workspaceId(), c.runId());
        operations.missing(c.workspaceId(), c.runId(), scope(c));
        long total = count(c, null);
        if (total > 2L * c.maxObjects()) throw DomainException.invalid("差异超过对象预算的两倍，请缩小范围");
        phase(c, "COMPLETE");
        runs.update(
                Wrappers.<SyncRunEntity>lambdaUpdate()
                        .eq(SyncRunEntity::getWorkspaceId, c.workspaceId())
                        .eq(SyncRunEntity::getId, c.runId())
                        .eq(SyncRunEntity::getState, "SCANNING")
                        .set(SyncRunEntity::getState, "READY")
                        .set(SyncRunEntity::getFinishedAt, OffsetDateTime.now())
                        .set(SyncRunEntity::getTotal, total)
                        .set(SyncRunEntity::getNewCount, count(c, "NEW"))
                        .set(SyncRunEntity::getUpdatedCount, count(c, "UPDATED"))
                        .set(SyncRunEntity::getMissingCount, count(c, "MISSING"))
                        .set(SyncRunEntity::getConflictCount, count(c, "CONFLICT")));
        catalog.recordEvent(
                c.workspaceId(), actor, "SYNC_SCAN_READY", c.runId(), "数据库分批快照完成并重新核对完整标识清单，等待确认");
    }

    private long count(Checkpoint c, String action) {
        return changes.selectCount(
                Wrappers.<SyncChangeEntity>lambdaQuery()
                        .eq(SyncChangeEntity::getWorkspaceId, c.workspaceId())
                        .eq(SyncChangeEntity::getRunId, c.runId())
                        .eq(action != null, SyncChangeEntity::getAction, action));
    }

    private String scope(Checkpoint c) {
        var task = sync.task(c.workspaceId(), c.taskId()).orElseThrow(DomainException::missing);
        return "gravitino+instance://"
                + c.connectionId()
                + "/"
                + segment(task.metalake())
                + "/"
                + segment(task.catalog())
                + "/"
                + segment(task.schema());
    }

    private static String segment(String s) {
        return java.net.URLEncoder.encode(s, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    @Override
    public Progress progress(String workspace, String run) {
        checkpoint(workspace, run).orElseThrow(DomainException::missing);
        var row = checkpoints.selectById(run);
        var current = runs.selectById(run);
        return new Progress(
                run,
                row.getPhase(),
                row.getDiscovered(),
                row.getProcessed(),
                current.getLeaseUntil().toString());
    }

    @Override
    @Transaction
    public SyncRepository.Run apply(String workspace, String run, Actor actor) {
        writeAccess.requireAdministratorOwner(workspace, actor);
        var r = lockRun(workspace, run);
        var c = checkpoint(workspace, run).orElseThrow(DomainException::missing);
        if (!r.getState().equals("READY")
                || !c.phase().equals("COMPLETE")
                || r.getConflictCount() > 0) throw DomainException.conflict();
        workspaces.selectOne(
                Wrappers.<WorkspaceEntity>lambdaQuery()
                        .eq(WorkspaceEntity::getId, workspace)
                        .last("FOR UPDATE"));
        var connection =
                connections.selectOne(
                        Wrappers.<ConnectionEntity>lambdaQuery()
                                .eq(ConnectionEntity::getWorkspaceId, workspace)
                                .eq(ConnectionEntity::getId, c.connectionId())
                                .eq(ConnectionEntity::getVersion, c.connectionVersion())
                                .eq(ConnectionEntity::getEnabled, true)
                                .last("FOR SHARE"));
        var task =
                tasks.selectOne(
                        Wrappers.<SyncTaskEntity>lambdaQuery()
                                .eq(SyncTaskEntity::getWorkspaceId, workspace)
                                .eq(SyncTaskEntity::getId, c.taskId())
                                .eq(SyncTaskEntity::getVersion, c.taskVersion())
                                .last("FOR SHARE"));
        if (connection == null || task == null) throw DomainException.conflict();
        operations.lockAssets(workspace, run);
        operations.lockObservations(workspace, run);
        if (operations.stale(workspace, run) != 0) throw DomainException.conflict();
        operations.createAssets(workspace, run);
        if (operations.observations(workspace, run, scope(c)) != r.getTotal())
            throw DomainException.conflict();
        if (runs.update(
                        Wrappers.<SyncRunEntity>lambdaUpdate()
                                .eq(SyncRunEntity::getWorkspaceId, workspace)
                                .eq(SyncRunEntity::getId, run)
                                .eq(SyncRunEntity::getState, "READY")
                                .set(SyncRunEntity::getState, "APPLIED")
                                .set(SyncRunEntity::getFinishedAt, OffsetDateTime.now()))
                != 1) throw DomainException.conflict();
        discard(workspace, run);
        catalog.recordEvent(workspace, actor, "SYNC_PLAN_APPLIED", run, "批量确认差异并更新来源观测；保留现有业务描述");
        return sync.run(workspace, run).orElseThrow();
    }

    @Override
    @Transaction
    public void discard(String workspace, String run) {
        int removed =
                objects.delete(
                        Wrappers.<ScanObjectEntity>lambdaQuery()
                                .eq(ScanObjectEntity::getWorkspaceId, workspace)
                                .eq(ScanObjectEntity::getRunId, run));
        if (removed > 0
                && workspaces.update(
                                Wrappers.<WorkspaceEntity>lambdaUpdate()
                                        .eq(WorkspaceEntity::getId, workspace)
                                        .ge(WorkspaceEntity::getStagedObjects, (long) removed)
                                        .setSql("staged_objects=staged_objects-" + removed))
                        != 1) throw new IllegalStateException("Staged quota invariant violated");
    }

    private static Checkpoint checkpoint(ScanCheckpointEntity e) {
        return new Checkpoint(
                e.getId(),
                e.getWorkspaceId(),
                e.getTaskId(),
                e.getConnectionId(),
                e.getTaskVersion(),
                e.getSettingsVersion(),
                e.getConnectionVersion(),
                e.getMaxObjects(),
                e.getTimeoutSeconds(),
                e.getExecutor(),
                e.getPhase());
    }
}

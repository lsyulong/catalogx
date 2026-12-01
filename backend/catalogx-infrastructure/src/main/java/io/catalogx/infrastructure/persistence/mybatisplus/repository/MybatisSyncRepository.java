package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import io.catalogx.core.*;
import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.sync.SyncRepository;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.*;
import java.util.*;

@Component
public class MybatisSyncRepository implements SyncRepository {
    @Db("catalogx")
    private SyncTaskMapper tasks;

    @Db("catalogx")
    private SyncRunMapper runs;

    @Db("catalogx")
    private SyncChangeMapper changes;

    @Db("catalogx")
    private AssetObservationMapper observations;

    @Db("catalogx")
    private AssetMapper assets;

    @Db("catalogx")
    private WorkspaceMapper workspaces;

    @Inject private CatalogRepository catalog;

    @Override
    public PageSlice<Task> tasks(String workspace, int page, int size) {
        var result =
                tasks.selectPage(
                        new Page<>(page, size),
                        Wrappers.<SyncTaskEntity>lambdaQuery()
                                .eq(SyncTaskEntity::getWorkspaceId, workspace)
                                .orderByAsc(SyncTaskEntity::getName)
                                .orderByAsc(SyncTaskEntity::getId));
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisSyncRepository::task).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public Optional<Task> task(String workspace, String id) {
        return Optional.ofNullable(
                        tasks.selectOne(
                                Wrappers.<SyncTaskEntity>lambdaQuery()
                                        .eq(SyncTaskEntity::getWorkspaceId, workspace)
                                        .eq(SyncTaskEntity::getId, id)))
                .map(MybatisSyncRepository::task);
    }

    private SyncTaskEntity lockTask(String workspace, String id) {
        return Optional.ofNullable(
                        tasks.selectOne(
                                Wrappers.<SyncTaskEntity>lambdaQuery()
                                        .eq(SyncTaskEntity::getWorkspaceId, workspace)
                                        .eq(SyncTaskEntity::getId, id)
                                        .last("FOR UPDATE")))
                .orElseThrow(DomainException::missing);
    }

    private void idle(String workspace, String id) {
        if (runs.selectCount(
                        Wrappers.<SyncRunEntity>lambdaQuery()
                                .eq(SyncRunEntity::getWorkspaceId, workspace)
                                .eq(SyncRunEntity::getTaskId, id)
                                .in(SyncRunEntity::getState, List.of("SCANNING", "READY")))
                > 0) throw new DomainException(409, "SYNC_ACTIVE", "请先完成或丢弃当前差异，再操作任务");
    }

    @Override
    @Transaction
    public Task save(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String name,
            String metalake,
            String cat,
            String schema,
            List<String> kinds,
            int interval,
            boolean enabled) {
        SyncTaskEntity item;
        if (id == null) {
            if (workspaces.selectOne(
                            Wrappers.<WorkspaceEntity>lambdaQuery()
                                    .eq(WorkspaceEntity::getId, workspace)
                                    .last("FOR UPDATE"))
                    == null) throw DomainException.missing();
            if (tasks.selectCount(
                            Wrappers.<SyncTaskEntity>lambdaQuery()
                                    .eq(SyncTaskEntity::getWorkspaceId, workspace))
                    >= 100) throw DomainException.invalid("每空间最多保存 100 个同步任务");
            item = new SyncTaskEntity();
            item.setId(uuid());
            item.setWorkspaceId(workspace);
            item.setVersion(0L);
            item.setDeleted(false);
        } else {
            item = lockTask(workspace, id);
            idle(workspace, id);
            if (!Objects.equals(item.getVersion(), version)) throw DomainException.conflict();
            item.setVersion(version + 1);
        }
        item.setName(name);
        item.setMetalake(metalake);
        item.setCatalog(cat);
        item.setSchemaName(schema);
        item.setKinds(String.join(",", kinds));
        item.setIntervalSeconds(interval);
        item.setEnabled(enabled);
        item.setOwnerId(actor.id());
        item.setNextScanAt(now().plusSeconds(Math.max(interval, 300)));
        if (id == null) tasks.insert(item);
        else if (tasks.update(
                        item,
                        Wrappers.<SyncTaskEntity>lambdaUpdate()
                                .eq(SyncTaskEntity::getWorkspaceId, workspace)
                                .eq(SyncTaskEntity::getId, id)
                                .eq(SyncTaskEntity::getVersion, version))
                != 1) throw DomainException.conflict();
        catalog.recordEvent(
                workspace,
                actor,
                id == null ? "SYNC_TASK_CREATED" : "SYNC_TASK_UPDATED",
                item.getId(),
                "保存目录同步任务");
        return task(item);
    }

    @Override
    @Transaction
    public void delete(String workspace, Actor actor, String id, long version) {
        lockTask(workspace, id);
        idle(workspace, id);
        if (tasks.delete(
                        Wrappers.<SyncTaskEntity>lambdaQuery()
                                .eq(SyncTaskEntity::getWorkspaceId, workspace)
                                .eq(SyncTaskEntity::getId, id)
                                .eq(SyncTaskEntity::getVersion, version))
                != 1) throw DomainException.conflict();
        catalog.recordEvent(workspace, actor, "SYNC_TASK_DELETED", id, "删除目录同步任务");
    }

    @Override
    public List<Task> due(Instant instant) {
        return tasks
                .selectList(
                        Wrappers.<SyncTaskEntity>lambdaQuery()
                                .eq(SyncTaskEntity::getEnabled, true)
                                .gt(SyncTaskEntity::getIntervalSeconds, 0)
                                .le(SyncTaskEntity::getNextScanAt, time(instant))
                                .notExists(
                                        "SELECT 1 FROM cx_sync_run r WHERE r.task_id ="
                                                + " cx_sync_task.id AND r.state IN"
                                                + " ('SCANNING','READY')")
                                .orderByAsc(SyncTaskEntity::getNextScanAt)
                                .orderByAsc(SyncTaskEntity::getId)
                                .last("LIMIT 10"))
                .stream()
                .map(MybatisSyncRepository::task)
                .toList();
    }

    @Override
    @Transaction
    public void pause(Task task, Actor actor) {
        if (tasks.update(
                        Wrappers.<SyncTaskEntity>lambdaUpdate()
                                .eq(SyncTaskEntity::getWorkspaceId, task.workspaceId())
                                .eq(SyncTaskEntity::getId, task.id())
                                .eq(SyncTaskEntity::getVersion, task.version())
                                .set(SyncTaskEntity::getEnabled, false)
                                .set(SyncTaskEntity::getVersion, task.version() + 1))
                == 1)
            catalog.recordEvent(
                    task.workspaceId(), actor, "SYNC_TASK_PAUSED", task.id(), "执行身份已失效，暂停自动扫描");
    }

    @Override
    @Transaction
    public Run begin(Task task, Actor actor) {
        var item = lockTask(task.workspaceId(), task.id());
        if (!item.getVersion().equals(task.version())) throw DomainException.conflict();
        idle(task.workspaceId(), task.id());
        if (!item.getEnabled()) throw DomainException.invalid("任务已停用");
        var run = new SyncRunEntity();
        run.setId(uuid());
        run.setWorkspaceId(task.workspaceId());
        run.setTaskId(task.id());
        run.setActorId(actor.id());
        run.setState("SCANNING");
        run.setStartedAt(now());
        run.setLeaseUntil(now().plusSeconds(180));
        run.setTotal(0);
        run.setNewCount(0);
        run.setUpdatedCount(0);
        run.setMissingCount(0);
        run.setConflictCount(0);
        run.setMessage("");
        runs.insert(run);
        tasks.update(
                Wrappers.<SyncTaskEntity>lambdaUpdate()
                        .eq(SyncTaskEntity::getWorkspaceId, task.workspaceId())
                        .eq(SyncTaskEntity::getId, task.id())
                        .eq(SyncTaskEntity::getVersion, task.version())
                        .set(
                                SyncTaskEntity::getNextScanAt,
                                now().plusSeconds(Math.max(task.intervalSeconds(), 300))));
        catalog.recordEvent(
                task.workspaceId(), actor, "SYNC_SCAN_STARTED", run.getId(), "开始只读目录扫描");
        return run(run);
    }

    @Override
    public Optional<Run> run(String workspace, String id) {
        return Optional.ofNullable(
                        runs.selectOne(
                                Wrappers.<SyncRunEntity>lambdaQuery()
                                        .eq(SyncRunEntity::getWorkspaceId, workspace)
                                        .eq(SyncRunEntity::getId, id)))
                .map(MybatisSyncRepository::run);
    }

    private SyncRunEntity lockRun(String workspace, String id) {
        return Optional.ofNullable(
                        runs.selectOne(
                                Wrappers.<SyncRunEntity>lambdaQuery()
                                        .eq(SyncRunEntity::getWorkspaceId, workspace)
                                        .eq(SyncRunEntity::getId, id)
                                        .last("FOR UPDATE")))
                .orElseThrow(DomainException::missing);
    }

    @Override
    public PageSlice<Run> runs(String workspace, String taskId, int page, int size) {
        var query =
                Wrappers.<SyncRunEntity>lambdaQuery()
                        .eq(SyncRunEntity::getWorkspaceId, workspace)
                        .orderByDesc(SyncRunEntity::getStartedAt)
                        .orderByAsc(SyncRunEntity::getId);
        if (!taskId.isBlank()) query.eq(SyncRunEntity::getTaskId, taskId);
        var result = runs.selectPage(new Page<>(page, size), query);
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisSyncRepository::run).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public boolean active(String workspace, String id) {
        return runs.selectCount(
                        Wrappers.<SyncRunEntity>lambdaQuery()
                                .eq(SyncRunEntity::getWorkspaceId, workspace)
                                .eq(SyncRunEntity::getId, id)
                                .eq(SyncRunEntity::getState, "SCANNING")
                                .gt(SyncRunEntity::getLeaseUntil, now()))
                == 1;
    }

    @Override
    @Transaction
    public void complete(Task task, Run run, Actor actor, List<External> snapshot) {
        var stored = lockRun(task.workspaceId(), run.id());
        if (!stored.getState().equals("SCANNING") || !stored.getLeaseUntil().isAfter(now()))
            throw DomainException.conflict();
        String scope = CatalogImportService.scope(task.metalake(), task.catalog(), task.schema());
        var previous =
                observations.selectList(
                        Wrappers.<AssetObservationEntity>lambdaQuery()
                                .eq(AssetObservationEntity::getWorkspaceId, task.workspaceId())
                                .eq(AssetObservationEntity::getSourceScope, scope)
                                .in(AssetObservationEntity::getKind, task.kinds()));
        Map<String, AssetObservationEntity> old = new HashMap<>();
        previous.forEach(o -> old.put(o.getSource(), o));
        Set<String> seen = new HashSet<>();
        List<SyncChangeEntity> plan = new ArrayList<>();
        if (snapshot.size() > 500) throw DomainException.invalid("单任务超过 500 项，请拆分 Schema 或类型");
        for (var value : snapshot) {
            if (!seen.add(value.source())) throw DomainException.invalid("上游返回重复资产，扫描结果未采用");
            var asset =
                    assets.selectOne(
                            Wrappers.<AssetEntity>lambdaQuery()
                                    .eq(AssetEntity::getWorkspaceId, task.workspaceId())
                                    .eq(AssetEntity::getQualifiedName, value.qualifiedName()));
            var prior = old.get(value.source());
            String action =
                    asset == null
                            ? "NEW"
                            : !asset.getSource().equals(value.source())
                                            || !asset.getKind().equals(value.kind())
                                    ? "CONFLICT"
                                    : prior == null
                                                    || !prior.getAssetId().equals(asset.getId())
                                                    || !prior.getName().equals(value.name())
                                                    || !prior.getDescription()
                                                            .equals(value.description())
                                                    || !prior.getState().equals("PRESENT")
                                            ? "UPDATED"
                                            : "UNCHANGED";
            plan.add(
                    change(
                            task,
                            run,
                            value,
                            action,
                            asset,
                            prior,
                            action.equals("CONFLICT") ? "同名资产属于其他来源，请处理冲突后重新扫描" : ""));
        }
        for (var prior : previous)
            if (!seen.contains(prior.getSource())) {
                var asset =
                        assets.selectOne(
                                Wrappers.<AssetEntity>lambdaQuery()
                                        .eq(AssetEntity::getWorkspaceId, task.workspaceId())
                                        .eq(AssetEntity::getId, prior.getAssetId()));
                if (asset != null)
                    plan.add(
                            change(
                                    task,
                                    run,
                                    new External(
                                            prior.getSource(),
                                            asset.getQualifiedName(),
                                            prior.getName(),
                                            prior.getKind(),
                                            prior.getDescription()),
                                    "MISSING",
                                    asset,
                                    prior,
                                    "本次完整扫描未发现；确认后仅标记来源缺失，不删除资产"));
            }
        if (plan.size() > 1000) throw DomainException.invalid("差异超过 1000 项，请调整同步范围");
        for (var item : plan) changes.insert(item);
        if (runs.update(
                        Wrappers.<SyncRunEntity>lambdaUpdate()
                                .eq(SyncRunEntity::getWorkspaceId, task.workspaceId())
                                .eq(SyncRunEntity::getId, run.id())
                                .eq(SyncRunEntity::getState, "SCANNING")
                                .set(SyncRunEntity::getState, "READY")
                                .set(SyncRunEntity::getFinishedAt, now())
                                .set(SyncRunEntity::getTotal, plan.size())
                                .set(SyncRunEntity::getNewCount, count(plan, "NEW"))
                                .set(SyncRunEntity::getUpdatedCount, count(plan, "UPDATED"))
                                .set(SyncRunEntity::getMissingCount, count(plan, "MISSING"))
                                .set(SyncRunEntity::getConflictCount, count(plan, "CONFLICT")))
                != 1) throw DomainException.conflict();
        catalog.recordEvent(task.workspaceId(), actor, "SYNC_SCAN_READY", run.id(), "目录差异已生成，等待确认");
    }

    private static int count(List<SyncChangeEntity> plan, String action) {
        return (int) plan.stream().filter(c -> c.getAction().equals(action)).count();
    }

    private static SyncChangeEntity change(
            Task task,
            Run run,
            External value,
            String action,
            AssetEntity asset,
            AssetObservationEntity old,
            String reason) {
        var item = new SyncChangeEntity();
        item.setId(uuid());
        item.setWorkspaceId(task.workspaceId());
        item.setRunId(run.id());
        item.setSource(value.source());
        item.setQualifiedName(value.qualifiedName());
        item.setName(value.name());
        item.setKind(value.kind());
        item.setDescription(value.description());
        item.setAction(action);
        item.setAssetId(asset == null ? null : asset.getId());
        item.setAssetVersion(asset == null ? null : asset.getVersion());
        item.setObservationVersion(old == null ? null : old.getVersion());
        item.setReason(reason);
        return item;
    }

    @Override
    @Transaction
    public void finish(String workspace, String id, Actor actor, String state, String message) {
        var stored = lockRun(workspace, id);
        if (!Set.of("SCANNING", "READY").contains(stored.getState()))
            throw DomainException.conflict();
        if (!Set.of("FAILED", "CANCELLED", "INTERRUPTED").contains(state))
            throw DomainException.invalid("无效扫描终态");
        runs.update(
                Wrappers.<SyncRunEntity>lambdaUpdate()
                        .eq(SyncRunEntity::getWorkspaceId, workspace)
                        .eq(SyncRunEntity::getId, id)
                        .eq(SyncRunEntity::getState, stored.getState())
                        .set(SyncRunEntity::getState, state)
                        .set(SyncRunEntity::getMessage, message)
                        .set(SyncRunEntity::getFinishedAt, now()));
        catalog.recordEvent(workspace, actor, "SYNC_SCAN_" + state, id, "目录扫描状态：" + state);
    }

    @Override
    @Transaction
    public void expire(Instant instant) {
        var expired =
                runs.selectList(
                        Wrappers.<SyncRunEntity>lambdaQuery()
                                .eq(SyncRunEntity::getState, "SCANNING")
                                .le(SyncRunEntity::getLeaseUntil, time(instant))
                                .orderByAsc(SyncRunEntity::getId)
                                .last("LIMIT 100 FOR UPDATE SKIP LOCKED"));
        for (var item : expired) {
            runs.update(
                    Wrappers.<SyncRunEntity>lambdaUpdate()
                            .eq(SyncRunEntity::getWorkspaceId, item.getWorkspaceId())
                            .eq(SyncRunEntity::getId, item.getId())
                            .eq(SyncRunEntity::getState, "SCANNING")
                            .set(SyncRunEntity::getState, "INTERRUPTED")
                            .set(SyncRunEntity::getFinishedAt, now())
                            .set(SyncRunEntity::getMessage, "扫描执行进程已失效，请重新扫描"));
            var user = catalog.userById(item.getActorId()).orElseThrow(DomainException::missing);
            catalog.recordEvent(
                    item.getWorkspaceId(),
                    new Actor(user.id(), user.displayName(), user.administrator()),
                    "SYNC_SCAN_INTERRUPTED",
                    item.getId(),
                    "回收失效目录扫描");
        }
    }

    @Override
    public PageSlice<Change> changes(String workspace, String runId, int page, int size) {
        return changes(workspace, runId, page, size, "");
    }

    @Override
    public PageSlice<Change> changes(
            String workspace, String runId, int page, int size, String action) {
        var result =
                changes.selectPage(
                        new Page<>(page, size),
                        Wrappers.<SyncChangeEntity>lambdaQuery()
                                .eq(SyncChangeEntity::getWorkspaceId, workspace)
                                .eq(SyncChangeEntity::getRunId, runId)
                                .eq(!action.isEmpty(), SyncChangeEntity::getAction, action)
                                .orderByAsc(SyncChangeEntity::getAction)
                                .orderByAsc(SyncChangeEntity::getSource));
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisSyncRepository::change).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public Run apply(String workspace, String id, Actor actor) {
        var run = lockRun(workspace, id);
        if (!run.getState().equals("READY")) throw DomainException.conflict();
        if (run.getConflictCount() > 0)
            throw new DomainException(409, "SYNC_CONFLICT", "请先处理同名来源冲突，丢弃此计划并重新扫描");
        var task = task(workspace, run.getTaskId()).orElseThrow(DomainException::missing);
        String scope = CatalogImportService.scope(task.metalake(), task.catalog(), task.schema());
        var plan =
                changes.selectList(
                        Wrappers.<SyncChangeEntity>lambdaQuery()
                                .eq(SyncChangeEntity::getWorkspaceId, workspace)
                                .eq(SyncChangeEntity::getRunId, id)
                                .orderByAsc(SyncChangeEntity::getSource));
        for (var item : plan) {
            String assetId = item.getAssetId();
            if (assetId != null) {
                var asset =
                        assets.selectOne(
                                Wrappers.<AssetEntity>lambdaQuery()
                                        .eq(AssetEntity::getWorkspaceId, workspace)
                                        .eq(AssetEntity::getId, assetId)
                                        .eq(AssetEntity::getVersion, item.getAssetVersion())
                                        .eq(AssetEntity::getSource, item.getSource())
                                        .last("FOR UPDATE"));
                if (asset == null) throw DomainException.conflict();
            } else {
                var asset =
                        catalog.createAsset(
                                workspace,
                                item.getName(),
                                item.getQualifiedName(),
                                item.getKind(),
                                item.getDescription(),
                                actor);
                assetId = asset.id();
                if (assets.update(
                                Wrappers.<AssetEntity>lambdaUpdate()
                                        .eq(AssetEntity::getWorkspaceId, workspace)
                                        .eq(AssetEntity::getId, assetId)
                                        .eq(AssetEntity::getVersion, 0L)
                                        .set(AssetEntity::getSource, item.getSource()))
                        != 1) throw DomainException.conflict();
            }
            var old =
                    observations.selectOne(
                            Wrappers.<AssetObservationEntity>lambdaQuery()
                                    .eq(AssetObservationEntity::getWorkspaceId, workspace)
                                    .eq(AssetObservationEntity::getSource, item.getSource())
                                    .last("FOR UPDATE"));
            if (!Objects.equals(
                    old == null ? null : old.getVersion(), item.getObservationVersion()))
                throw DomainException.conflict();
            var observation = old == null ? new AssetObservationEntity() : old;
            observation.setId(old == null ? uuid() : old.getId());
            observation.setWorkspaceId(workspace);
            observation.setAssetId(assetId);
            observation.setSource(item.getSource());
            observation.setSourceScope(scope);
            observation.setName(item.getName());
            observation.setKind(item.getKind());
            observation.setDescription(item.getDescription());
            observation.setState(item.getAction().equals("MISSING") ? "MISSING" : "PRESENT");
            observation.setObservedAt(run.getFinishedAt());
            observation.setVersion(old == null ? 0L : item.getObservationVersion() + 1);
            if (old == null) observations.insert(observation);
            else if (observations.update(
                            observation,
                            Wrappers.<AssetObservationEntity>lambdaUpdate()
                                    .eq(AssetObservationEntity::getWorkspaceId, workspace)
                                    .eq(AssetObservationEntity::getId, old.getId())
                                    .eq(
                                            AssetObservationEntity::getVersion,
                                            item.getObservationVersion()))
                    != 1) throw DomainException.conflict();
        }
        runs.update(
                Wrappers.<SyncRunEntity>lambdaUpdate()
                        .eq(SyncRunEntity::getWorkspaceId, workspace)
                        .eq(SyncRunEntity::getId, id)
                        .eq(SyncRunEntity::getState, "READY")
                        .set(SyncRunEntity::getState, "APPLIED")
                        .set(SyncRunEntity::getFinishedAt, now()));
        catalog.recordEvent(workspace, actor, "SYNC_PLAN_APPLIED", id, "确认目录差异并更新来源状态");
        return run(workspace, id).orElseThrow();
    }

    @Override
    public Optional<Observation> observation(String workspace, String assetId) {
        if (catalog.asset(workspace, assetId).isEmpty()) return Optional.empty();
        return Optional.ofNullable(
                        observations.selectOne(
                                Wrappers.<AssetObservationEntity>lambdaQuery()
                                        .eq(AssetObservationEntity::getWorkspaceId, workspace)
                                        .eq(AssetObservationEntity::getAssetId, assetId)))
                .map(
                        o ->
                                new Observation(
                                        o.getAssetId(),
                                        o.getSource(),
                                        o.getName(),
                                        o.getKind(),
                                        o.getDescription(),
                                        o.getState(),
                                        o.getVersion(),
                                        o.getObservedAt().toInstant()));
    }

    private static String uuid() {
        return UUID.randomUUID().toString();
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static OffsetDateTime time(Instant value) {
        return value.atOffset(ZoneOffset.UTC);
    }

    private static Task task(SyncTaskEntity t) {
        return new Task(
                t.getId(),
                t.getWorkspaceId(),
                t.getName(),
                t.getMetalake(),
                t.getCatalog(),
                t.getSchemaName(),
                List.of(t.getKinds().split(",")),
                t.getIntervalSeconds(),
                t.getEnabled(),
                t.getOwnerId(),
                t.getVersion(),
                t.getNextScanAt().toInstant());
    }

    private static Run run(SyncRunEntity r) {
        return new Run(
                r.getId(),
                r.getWorkspaceId(),
                r.getTaskId(),
                r.getActorId(),
                r.getState(),
                r.getStartedAt().toInstant(),
                r.getFinishedAt() == null ? null : r.getFinishedAt().toInstant(),
                r.getLeaseUntil().toInstant(),
                r.getTotal(),
                r.getNewCount(),
                r.getUpdatedCount(),
                r.getMissingCount(),
                r.getConflictCount(),
                r.getMessage());
    }

    private static Change change(SyncChangeEntity c) {
        return new Change(
                c.getId(),
                c.getRunId(),
                c.getSource(),
                c.getQualifiedName(),
                c.getName(),
                c.getKind(),
                c.getDescription(),
                c.getAction(),
                c.getAssetId(),
                c.getAssetVersion(),
                c.getObservationVersion(),
                c.getReason());
    }
}

package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import io.catalogx.core.*;
import io.catalogx.core.analysis.AnalysisRepository;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.*;
import java.util.*;

@Component
public class MybatisAnalysisRepository implements AnalysisRepository {
    @Db("catalogx")
    private QueryRunMapper runs;

    @Db("catalogx")
    private SavedAnalysisMapper saved;

    @Db("catalogx")
    private UpstreamOperationMapper operations;

    @Db("catalogx")
    private CatalogBindingMapper bindings;

    @Inject private CatalogRepository audit;

    @Override
    @Transaction
    public void beginRun(Run run, Actor actor) {
        QueryRunEntity entity = new QueryRunEntity();
        entity.setId(run.id());
        entity.setWorkspaceId(run.workspaceId());
        entity.setActorId(actor.id());
        entity.setSql(run.sql());
        entity.setMaxRows(run.maxRows());
        entity.setState("RUNNING");
        entity.setStartedAt(time(run.startedAt()));
        entity.setRowCount(0);
        entity.setTruncated(false);
        entity.setMessage("");
        runs.insert(entity);
        audit.recordEvent(run.workspaceId(), actor, "QUERY_SUBMITTED", run.id(), "提交 SQL 分析");
    }

    @Override
    @Transaction
    public boolean finishRun(
            String workspace,
            String id,
            Actor actor,
            String state,
            int count,
            boolean truncated,
            String message,
            Instant finishedAt) {
        int changed =
                runs.update(
                        Wrappers.<QueryRunEntity>lambdaUpdate()
                                .eq(QueryRunEntity::getWorkspaceId, workspace)
                                .eq(QueryRunEntity::getActorId, actor.id())
                                .eq(QueryRunEntity::getId, id)
                                .eq(QueryRunEntity::getState, "RUNNING")
                                .set(QueryRunEntity::getState, state)
                                .set(QueryRunEntity::getRowCount, count)
                                .set(QueryRunEntity::getTruncated, truncated)
                                .set(QueryRunEntity::getMessage, message)
                                .set(QueryRunEntity::getFinishedAt, time(finishedAt)));
        if (changed == 1)
            audit.recordEvent(workspace, actor, "QUERY_" + state, id, "SQL 分析状态：" + state);
        return changed == 1;
    }

    @Override
    public Optional<Run> run(String workspace, String id, String actorId) {
        return Optional.ofNullable(
                        runs.selectOne(
                                Wrappers.<QueryRunEntity>lambdaQuery()
                                        .eq(QueryRunEntity::getWorkspaceId, workspace)
                                        .eq(QueryRunEntity::getActorId, actorId)
                                        .eq(QueryRunEntity::getId, id)))
                .map(MybatisAnalysisRepository::run);
    }

    @Override
    public PageSlice<Run> runs(
            String workspace, String actorId, String search, String state, int page, int size) {
        var query =
                Wrappers.<QueryRunEntity>lambdaQuery()
                        .eq(QueryRunEntity::getWorkspaceId, workspace)
                        .eq(QueryRunEntity::getActorId, actorId)
                        .orderByDesc(QueryRunEntity::getStartedAt)
                        .orderByAsc(QueryRunEntity::getId);
        if (!search.isBlank()) query.like(QueryRunEntity::getSql, search);
        if (!state.isBlank()) query.eq(QueryRunEntity::getState, state);
        var result = runs.selectPage(new Page<>(page, size), query);
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisAnalysisRepository::run).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public PageSlice<Saved> saved(
            String workspace, String actorId, String search, int page, int size) {
        var query =
                Wrappers.<SavedAnalysisEntity>lambdaQuery()
                        .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                        .eq(SavedAnalysisEntity::getActorId, actorId)
                        .orderByDesc(SavedAnalysisEntity::getUpdatedAt)
                        .orderByAsc(SavedAnalysisEntity::getId);
        if (!search.isBlank()) query.like(SavedAnalysisEntity::getName, search);
        var result = saved.selectPage(new Page<>(page, size), query);
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisAnalysisRepository::saved).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public Saved save(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String name,
            String sql,
            int maxRows) {
        if (id == null) {
            SavedAnalysisEntity entity = new SavedAnalysisEntity();
            entity.setId(UUID.randomUUID().toString());
            entity.setWorkspaceId(workspace);
            entity.setActorId(actor.id());
            entity.setName(name);
            entity.setSql(sql);
            entity.setMaxRows(maxRows);
            entity.setVersion(0L);
            entity.setUpdatedAt(OffsetDateTime.now(ZoneOffset.UTC));
            saved.insert(entity);
            audit.recordEvent(workspace, actor, "ANALYSIS_SAVED", entity.getId(), "保存分析 " + name);
            return saved(entity);
        }
        SavedAnalysisEntity existing = findSaved(workspace, actor.id(), id);
        if (version == null || version < 0) throw DomainException.invalid("必须提供分析版本号");
        int changed =
                saved.update(
                        Wrappers.<SavedAnalysisEntity>lambdaUpdate()
                                .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                                .eq(SavedAnalysisEntity::getActorId, actor.id())
                                .eq(SavedAnalysisEntity::getId, id)
                                .eq(SavedAnalysisEntity::getVersion, version)
                                .set(SavedAnalysisEntity::getName, name)
                                .set(SavedAnalysisEntity::getSql, sql)
                                .set(SavedAnalysisEntity::getMaxRows, maxRows)
                                .set(SavedAnalysisEntity::getVersion, version + 1)
                                .set(
                                        SavedAnalysisEntity::getUpdatedAt,
                                        OffsetDateTime.now(ZoneOffset.UTC)));
        if (changed != 1) throw DomainException.conflict();
        audit.recordEvent(workspace, actor, "ANALYSIS_UPDATED", existing.getId(), "更新分析 " + name);
        return saved(findSaved(workspace, actor.id(), id));
    }

    @Override
    @Transaction
    public void deleteSaved(String workspace, Actor actor, String id, long version) {
        findSaved(workspace, actor.id(), id);
        int changed =
                saved.delete(
                        Wrappers.<SavedAnalysisEntity>lambdaQuery()
                                .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                                .eq(SavedAnalysisEntity::getActorId, actor.id())
                                .eq(SavedAnalysisEntity::getId, id)
                                .eq(SavedAnalysisEntity::getVersion, version));
        if (changed != 1) throw DomainException.conflict();
        audit.recordEvent(workspace, actor, "ANALYSIS_DELETED", id, "删除保存的分析");
    }

    private SavedAnalysisEntity findSaved(String workspace, String actorId, String id) {
        return Optional.ofNullable(
                        saved.selectOne(
                                Wrappers.<SavedAnalysisEntity>lambdaQuery()
                                        .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                                        .eq(SavedAnalysisEntity::getActorId, actorId)
                                        .eq(SavedAnalysisEntity::getId, id)))
                .orElseThrow(DomainException::missing);
    }

    @Override
    @Transaction
    public Operation beginOperation(String workspace, Actor actor, String operationId) {
        var item = new UpstreamOperationEntity();
        item.setId(UUID.randomUUID().toString());
        item.setWorkspaceId(workspace);
        item.setActorId(actor.id());
        item.setOperationId(operationId);
        item.setState("PENDING");
        item.setStartedAt(OffsetDateTime.now(ZoneOffset.UTC));
        item.setMessage("");
        operations.insert(item);
        audit.recordEvent(
                workspace, actor, "METADATA_REQUESTED", item.getId(), "提交目录操作 " + operationId);
        return operation(item);
    }

    @Override
    @Transaction
    public void finishOperation(
            String workspace, Actor actor, String id, String state, String message) {
        int changed =
                operations.update(
                        Wrappers.<UpstreamOperationEntity>lambdaUpdate()
                                .eq(UpstreamOperationEntity::getWorkspaceId, workspace)
                                .eq(UpstreamOperationEntity::getActorId, actor.id())
                                .eq(UpstreamOperationEntity::getId, id)
                                .eq(UpstreamOperationEntity::getState, "PENDING")
                                .set(UpstreamOperationEntity::getState, state)
                                .set(UpstreamOperationEntity::getMessage, message)
                                .set(
                                        UpstreamOperationEntity::getFinishedAt,
                                        OffsetDateTime.now(ZoneOffset.UTC)));
        if (changed != 1) throw DomainException.conflict();
        audit.recordEvent(workspace, actor, "METADATA_" + state, id, "目录操作状态：" + state);
    }

    @Override
    public PageSlice<Operation> operations(String workspace, int page, int size) {
        var result =
                operations.selectPage(
                        new Page<>(page, size),
                        Wrappers.<UpstreamOperationEntity>lambdaQuery()
                                .eq(UpstreamOperationEntity::getWorkspaceId, workspace)
                                .orderByDesc(UpstreamOperationEntity::getStartedAt)
                                .orderByAsc(UpstreamOperationEntity::getId));
        return new PageSlice<>(
                result.getRecords().stream().map(MybatisAnalysisRepository::operation).toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public List<Binding> bindings(String workspace) {
        return bindings
                .selectList(
                        Wrappers.<CatalogBindingEntity>lambdaQuery()
                                .eq(CatalogBindingEntity::getWorkspaceId, workspace)
                                .orderByAsc(CatalogBindingEntity::getMetalake)
                                .orderByAsc(CatalogBindingEntity::getCatalog))
                .stream()
                .map(MybatisAnalysisRepository::binding)
                .toList();
    }

    @Override
    @Transaction
    public Binding saveBinding(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String metalake,
            String catalog,
            String queryCatalog) {
        if (id == null) {
            var item = new CatalogBindingEntity();
            item.setId(UUID.randomUUID().toString());
            item.setWorkspaceId(workspace);
            item.setMetalake(metalake);
            item.setCatalog(catalog);
            item.setQueryCatalog(queryCatalog);
            item.setVersion(0L);
            try {
                bindings.insert(item);
            } catch (RuntimeException error) {
                for (Throwable cause = error; cause != null; cause = cause.getCause())
                    if (cause instanceof java.sql.SQLException sql
                            && "23505".equals(sql.getSQLState())) throw DomainException.conflict();
                throw error;
            }
            audit.recordEvent(workspace, actor, "QUERY_BINDING_CREATED", item.getId(), "配置目录查询映射");
            return binding(item);
        }
        var item =
                bindings.selectOne(
                        Wrappers.<CatalogBindingEntity>lambdaQuery()
                                .eq(CatalogBindingEntity::getWorkspaceId, workspace)
                                .eq(CatalogBindingEntity::getId, id));
        if (item == null) throw DomainException.missing();
        if (version == null || version < 0) throw DomainException.invalid("必须提供映射版本号");
        int changed =
                bindings.update(
                        Wrappers.<CatalogBindingEntity>lambdaUpdate()
                                .eq(CatalogBindingEntity::getWorkspaceId, workspace)
                                .eq(CatalogBindingEntity::getId, id)
                                .eq(CatalogBindingEntity::getVersion, version)
                                .set(CatalogBindingEntity::getQueryCatalog, queryCatalog)
                                .set(CatalogBindingEntity::getVersion, version + 1));
        if (changed != 1) throw DomainException.conflict();
        if (!item.getMetalake().equals(metalake) || !item.getCatalog().equals(catalog))
            throw DomainException.invalid("修改来源需要创建新的映射");
        audit.recordEvent(workspace, actor, "QUERY_BINDING_UPDATED", id, "更新目录查询映射");
        return new Binding(id, workspace, metalake, catalog, queryCatalog, version + 1);
    }

    @Override
    @Transaction
    public void deleteBinding(String workspace, Actor actor, String id, long version) {
        var item =
                bindings.selectOne(
                        Wrappers.<CatalogBindingEntity>lambdaQuery()
                                .eq(CatalogBindingEntity::getWorkspaceId, workspace)
                                .eq(CatalogBindingEntity::getId, id));
        if (item == null) throw DomainException.missing();
        if (bindings.delete(
                        Wrappers.<CatalogBindingEntity>lambdaQuery()
                                .eq(CatalogBindingEntity::getWorkspaceId, workspace)
                                .eq(CatalogBindingEntity::getId, id)
                                .eq(CatalogBindingEntity::getVersion, version))
                != 1) throw DomainException.conflict();
        audit.recordEvent(workspace, actor, "QUERY_BINDING_DELETED", id, "删除目录查询映射");
    }

    @Override
    @Transaction
    public void resolveOperation(
            String workspace, Actor actor, String id, String state, String message) {
        int changed =
                operations.update(
                        Wrappers.<UpstreamOperationEntity>lambdaUpdate()
                                .eq(UpstreamOperationEntity::getWorkspaceId, workspace)
                                .eq(UpstreamOperationEntity::getId, id)
                                .and(
                                        q ->
                                                q.eq(UpstreamOperationEntity::getState, "UNKNOWN")
                                                        .or(
                                                                r ->
                                                                        r.eq(
                                                                                        UpstreamOperationEntity
                                                                                                ::getState,
                                                                                        "PENDING")
                                                                                .lt(
                                                                                        UpstreamOperationEntity
                                                                                                ::getStartedAt,
                                                                                        OffsetDateTime
                                                                                                .now(
                                                                                                        ZoneOffset
                                                                                                                .UTC)
                                                                                                .minusSeconds(
                                                                                                        30))))
                                .set(UpstreamOperationEntity::getState, state)
                                .set(UpstreamOperationEntity::getMessage, message)
                                .set(
                                        UpstreamOperationEntity::getFinishedAt,
                                        OffsetDateTime.now(ZoneOffset.UTC)));
        if (changed != 1) throw DomainException.conflict();
        audit.recordEvent(workspace, actor, "METADATA_RECONCILED", id, "人工核对上游操作结果");
    }

    private static Binding binding(CatalogBindingEntity e) {
        return new Binding(
                e.getId(),
                e.getWorkspaceId(),
                e.getMetalake(),
                e.getCatalog(),
                e.getQueryCatalog(),
                e.getVersion());
    }

    private static OffsetDateTime time(Instant value) {
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static Run run(QueryRunEntity e) {
        return new Run(
                e.getId(),
                e.getWorkspaceId(),
                e.getActorId(),
                e.getSql(),
                e.getMaxRows(),
                e.getState(),
                instant(e.getStartedAt()),
                instant(e.getFinishedAt()),
                e.getRowCount(),
                e.getTruncated(),
                e.getMessage());
    }

    private static Saved saved(SavedAnalysisEntity e) {
        return new Saved(
                e.getId(),
                e.getWorkspaceId(),
                e.getActorId(),
                e.getName(),
                e.getSql(),
                e.getMaxRows(),
                e.getVersion(),
                instant(e.getUpdatedAt()));
    }

    private static Operation operation(UpstreamOperationEntity e) {
        return new Operation(
                e.getId(),
                e.getWorkspaceId(),
                e.getActorId(),
                e.getOperationId(),
                e.getState(),
                instant(e.getStartedAt()),
                instant(e.getFinishedAt()),
                e.getMessage());
    }
}

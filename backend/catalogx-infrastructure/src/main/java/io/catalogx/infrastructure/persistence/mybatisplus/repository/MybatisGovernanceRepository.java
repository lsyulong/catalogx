package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.core.*;
import io.catalogx.core.assets.*;
import io.catalogx.core.governance.GovernanceRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.OffsetDateTime;
import java.util.*;

@Component
public class MybatisGovernanceRepository implements GovernanceRepository {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Db("catalogx")
    private AssetMapper assets;

    @Db("catalogx")
    private AssetProfileMapper profiles;

    @Db("catalogx")
    private AccessRequestMapper requests;

    @Db("catalogx")
    private ResourceGrantMapper grants;

    @Db("catalogx")
    private LineageEdgeMapper edges;

    @Db("catalogx")
    private OpenLineageRunMapper lineageRuns;

    @Inject private CatalogRepository catalog;

    @Inject private WorkspaceWriteAccess writeAccess;

    private Asset asset(String workspace, String id) {
        return catalog.asset(workspace, id).orElseThrow(DomainException::missing);
    }

    // Parameters are bound by MyBatis-Plus. The expression's column is supplied only by constants
    // below.
    private static String visible(String column) {
        return "(NOT EXISTS(SELECT 1 FROM cx_asset_profile p WHERE p.id="
                + column
                + " AND p.workspace_id={0} AND p.restricted) OR EXISTS(SELECT 1 FROM"
                + " cx_resource_grant g WHERE g.asset_id="
                + column
                + " AND g.workspace_id={0} AND g.user_id={1} AND g.action IN"
                + " ('VIEW','MANAGE','QUERY','EXPORT') AND NOT g.revoked AND g.expires_at>now()))";
    }

    @Override
    public boolean permitted(String workspace, String asset, String user, Action action) {
        if (action == Action.VIEW) {
            var p = profiles.selectById(asset);
            if (p == null || !p.getRestricted()) return true;
        }
        return grants.selectCount(
                        Wrappers.<ResourceGrantEntity>lambdaQuery()
                                .eq(ResourceGrantEntity::getWorkspaceId, workspace)
                                .eq(ResourceGrantEntity::getAssetId, asset)
                                .eq(ResourceGrantEntity::getUserId, user)
                                .eq(
                                        action != Action.VIEW,
                                        ResourceGrantEntity::getAction,
                                        action.name())
                                .eq(ResourceGrantEntity::getRevoked, false)
                                .gt(ResourceGrantEntity::getExpiresAt, OffsetDateTime.now()))
                > 0;
    }

    @Override
    public PageSlice<Asset> search(
            String workspace, String user, boolean owner, String search, int page, int size) {
        var q =
                Wrappers.<AssetEntity>lambdaQuery()
                        .eq(AssetEntity::getWorkspaceId, workspace)
                        .orderByDesc(AssetEntity::getUpdatedAt)
                        .orderByAsc(AssetEntity::getId);
        if (!owner) q.apply(visible("cx_asset.id"), workspace, user);
        if (!search.isEmpty())
            q.apply(
                    "(name ILIKE {0} OR qualified_name ILIKE {0} OR description ILIKE {0} OR"
                        + " EXISTS(SELECT 1 FROM cx_asset_profile p WHERE p.id=cx_asset.id AND"
                        + " p.workspace_id={1} AND (p.search_text ILIKE {0} OR p.tags ILIKE {0} OR"
                        + " p.owner_id ILIKE {0})))",
                    "%" + search + "%", workspace);
        var result = assets.selectPage(new Page<>(page, size), q);
        return new PageSlice<>(
                result.getRecords().stream()
                        .map(
                                e ->
                                        new Asset(
                                                e.getId(),
                                                e.getWorkspaceId(),
                                                e.getName(),
                                                e.getQualifiedName(),
                                                e.getKind(),
                                                e.getDescription(),
                                                e.getSource(),
                                                e.getVersion(),
                                                e.getCreatedAt(),
                                                e.getUpdatedAt()))
                        .toList(),
                result.getTotal(),
                page,
                size);
    }

    @Override
    public List<Asset> lookup(String workspace, String user, boolean owner, List<String> ids) {
        if (ids.isEmpty()) return List.of();
        var q =
                Wrappers.<AssetEntity>lambdaQuery()
                        .eq(AssetEntity::getWorkspaceId, workspace)
                        .in(AssetEntity::getId, ids)
                        .orderByAsc(AssetEntity::getId);
        if (!owner) q.apply(visible("cx_asset.id"), workspace, user);
        return assets.selectList(q).stream()
                .map(
                        e ->
                                new Asset(
                                        e.getId(),
                                        e.getWorkspaceId(),
                                        e.getName(),
                                        e.getQualifiedName(),
                                        e.getKind(),
                                        e.getDescription(),
                                        e.getSource(),
                                        e.getVersion(),
                                        e.getCreatedAt(),
                                        e.getUpdatedAt()))
                .toList();
    }

    @Override
    public Profile profile(String workspace, String id) {
        asset(workspace, id);
        var p = profiles.selectById(id);
        if (p == null)
            return new Profile(id, workspace, List.of(), "", false, "DRAFT", Map.of(), "", 0);
        return profile(p);
    }

    @Override
    @Transaction
    public Profile saveProfile(
            String workspace,
            Actor actor,
            String id,
            long version,
            List<String> tags,
            String owner,
            boolean restricted,
            String status) {
        writeAccess.requireOwner(workspace, actor);
        lockAsset(workspace, id);
        var row = profiles.selectById(id);
        boolean fresh = row == null;
        if (fresh) {
            if (version != 0) throw DomainException.conflict();
            row = emptyProfile(workspace, id);
        } else if (row.getVersion() != version) throw DomainException.conflict();
        row.setTags(write(tags));
        row.setOwnerId(owner);
        row.setRestricted(restricted);
        row.setStatus(status);
        row.setVersion(version + 1);
        if (fresh) profiles.insert(row);
        else if (profiles.update(
                        row,
                        Wrappers.<AssetProfileEntity>lambdaUpdate()
                                .eq(AssetProfileEntity::getWorkspaceId, workspace)
                                .eq(AssetProfileEntity::getId, id)
                                .eq(AssetProfileEntity::getVersion, version))
                != 1) throw DomainException.conflict();
        catalog.recordEvent(workspace, actor, "ASSET_GOVERNANCE_UPDATED", id, "更新标签、归属、可见性及认证状态");
        return profile(row);
    }

    private void lockAsset(String workspace, String id) {
        if (assets.selectOne(
                        Wrappers.<AssetEntity>lambdaQuery()
                                .eq(AssetEntity::getWorkspaceId, workspace)
                                .eq(AssetEntity::getId, id)
                                .last("FOR UPDATE"))
                == null) throw DomainException.missing();
    }

    private static AssetProfileEntity emptyProfile(String workspace, String id) {
        var row = new AssetProfileEntity();
        row.setId(id);
        row.setWorkspaceId(workspace);
        row.setTags("[]");
        row.setOwnerId("");
        row.setRestricted(false);
        row.setStatus("DRAFT");
        row.setMetadata("{}");
        row.setSearchText("");
        row.setVersion(0L);
        return row;
    }

    @Override
    @Transaction
    public Profile observe(
            String workspace,
            Actor actor,
            String id,
            Map<String, Object> document,
            String searchText) {
        writeAccess.requireOwner(workspace, actor);
        lockAsset(workspace, id);
        var row = profiles.selectById(id);
        boolean fresh = row == null;
        if (fresh) row = emptyProfile(workspace, id);
        long old = row.getVersion();
        row.setMetadata(write(document));
        row.setSearchText(searchText);
        row.setObservedAt(OffsetDateTime.now());
        row.setVersion(old + 1);
        if (fresh) profiles.insert(row);
        else if (profiles.update(
                        row,
                        Wrappers.<AssetProfileEntity>lambdaUpdate()
                                .eq(AssetProfileEntity::getId, id)
                                .eq(AssetProfileEntity::getWorkspaceId, workspace)
                                .eq(AssetProfileEntity::getVersion, old))
                != 1) throw DomainException.conflict();
        catalog.recordEvent(workspace, actor, "ASSET_METADATA_OBSERVED", id, "刷新来源元数据投影；保留业务描述");
        return profile(row);
    }

    @Override
    @Transaction
    public Request request(
            String workspace, Actor actor, String asset, Action action, String reason) {
        writeAccess.requireMember(workspace, actor);
        lockAsset(workspace, asset);
        var pending =
                requests.selectOne(
                        Wrappers.<AccessRequestEntity>lambdaQuery()
                                .eq(AccessRequestEntity::getWorkspaceId, workspace)
                                .eq(AccessRequestEntity::getAssetId, asset)
                                .eq(AccessRequestEntity::getUserId, actor.id())
                                .eq(AccessRequestEntity::getAction, action.name())
                                .eq(AccessRequestEntity::getState, "PENDING"));
        if (pending != null) throw DomainException.conflict();
        var row = new AccessRequestEntity();
        row.setId(UUID.randomUUID().toString());
        row.setWorkspaceId(workspace);
        row.setAssetId(asset);
        row.setUserId(actor.id());
        row.setAction(action.name());
        row.setReason(reason);
        row.setState("PENDING");
        row.setDecision("");
        row.setCreatedAt(OffsetDateTime.now());
        row.setVersion(0L);
        requests.insert(row);
        catalog.recordEvent(workspace, actor, "ACCESS_REQUESTED", row.getId(), "申请资源操作权限");
        return request(row);
    }

    @Override
    public PageSlice<Request> requests(
            String workspace, String user, boolean owner, int page, int size) {
        var q =
                Wrappers.<AccessRequestEntity>lambdaQuery()
                        .eq(AccessRequestEntity::getWorkspaceId, workspace)
                        .eq(!owner, AccessRequestEntity::getUserId, user)
                        .orderByDesc(AccessRequestEntity::getCreatedAt)
                        .orderByAsc(AccessRequestEntity::getId);
        var r = requests.selectPage(new Page<>(page, size), q);
        return new PageSlice<>(
                r.getRecords().stream().map(MybatisGovernanceRepository::request).toList(),
                r.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public Request decide(
            String workspace,
            Actor actor,
            String id,
            long version,
            boolean approve,
            String decision,
            OffsetDateTime expiry) {
        writeAccess.requireOwner(workspace, actor);
        var row =
                requests.selectOne(
                        Wrappers.<AccessRequestEntity>lambdaQuery()
                                .eq(AccessRequestEntity::getWorkspaceId, workspace)
                                .eq(AccessRequestEntity::getId, id));
        if (row == null) throw DomainException.missing();
        if (!row.getState().equals("PENDING") || row.getVersion() != version)
            throw DomainException.conflict();
        if (row.getUserId().equals(actor.id())) throw DomainException.invalid("不能审批自己的申请");
        asset(workspace, row.getAssetId());
        if (catalog.role(workspace, row.getUserId()).isEmpty()
                || catalog.userById(row.getUserId()).filter(u -> u.enabled()).isEmpty())
            throw DomainException.denied();
        row.setState(approve ? "APPROVED" : "DENIED");
        row.setDecision(decision);
        row.setExpiresAt(expiry);
        row.setVersion(version + 1);
        if (requests.update(
                        row,
                        Wrappers.<AccessRequestEntity>lambdaUpdate()
                                .eq(AccessRequestEntity::getWorkspaceId, workspace)
                                .eq(AccessRequestEntity::getId, id)
                                .eq(AccessRequestEntity::getVersion, version)
                                .eq(AccessRequestEntity::getState, "PENDING"))
                != 1) throw DomainException.conflict();
        if (approve) {
            var grant = new ResourceGrantEntity();
            grant.setId(UUID.randomUUID().toString());
            grant.setWorkspaceId(workspace);
            grant.setAssetId(row.getAssetId());
            grant.setUserId(row.getUserId());
            grant.setAction(row.getAction());
            grant.setExpiresAt(expiry);
            grant.setRevoked(false);
            grant.setVersion(0L);
            grants.insert(grant);
        }
        catalog.recordEvent(
                workspace, actor, approve ? "ACCESS_APPROVED" : "ACCESS_DENIED", id, "完成访问申请审批");
        return request(row);
    }

    @Override
    public PageSlice<Grant> grants(
            String workspace, String user, boolean owner, int page, int size) {
        var r =
                grants.selectPage(
                        new Page<>(page, size),
                        Wrappers.<ResourceGrantEntity>lambdaQuery()
                                .eq(ResourceGrantEntity::getWorkspaceId, workspace)
                                .eq(!owner, ResourceGrantEntity::getUserId, user)
                                .orderByDesc(ResourceGrantEntity::getExpiresAt)
                                .orderByAsc(ResourceGrantEntity::getId));
        return new PageSlice<>(
                r.getRecords().stream().map(MybatisGovernanceRepository::grant).toList(),
                r.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public Grant revoke(String workspace, Actor actor, String id, long version) {
        writeAccess.requireOwner(workspace, actor);
        var row =
                grants.selectOne(
                        Wrappers.<ResourceGrantEntity>lambdaQuery()
                                .eq(ResourceGrantEntity::getWorkspaceId, workspace)
                                .eq(ResourceGrantEntity::getId, id));
        if (row == null) throw DomainException.missing();
        if (row.getRevoked() || row.getVersion() != version) throw DomainException.conflict();
        row.setRevoked(true);
        row.setVersion(version + 1);
        if (grants.update(
                        row,
                        Wrappers.<ResourceGrantEntity>lambdaUpdate()
                                .eq(ResourceGrantEntity::getWorkspaceId, workspace)
                                .eq(ResourceGrantEntity::getId, id)
                                .eq(ResourceGrantEntity::getVersion, version)
                                .eq(ResourceGrantEntity::getRevoked, false))
                != 1) throw DomainException.conflict();
        catalog.recordEvent(workspace, actor, "ACCESS_REVOKED", id, "撤销资源权限");
        return grant(row);
    }

    @Override
    @Transaction
    public Edge ingest(
            String workspace,
            Actor actor,
            String event,
            String from,
            String to,
            String source,
            OffsetDateTime observed) {
        writeAccess.requireOwner(workspace, actor);
        asset(workspace, from);
        asset(workspace, to);
        return persistEdge(
                workspace, actor, new LineageEvent(event, from, to, source, observed, List.of()));
    }

    private Edge persistEdge(String workspace, Actor actor, LineageEvent event) {
        var old =
                edges.selectOne(
                        Wrappers.<LineageEdgeEntity>lambdaQuery()
                                .eq(LineageEdgeEntity::getWorkspaceId, workspace)
                                .eq(LineageEdgeEntity::getEventId, event.eventId()));
        if (old != null) {
            if (!old.getSourceId().equals(event.sourceId())
                    || !old.getTargetId().equals(event.targetId())
                    || !old.getSource().equals(event.source())
                    || !old.getObservedAt().toInstant().equals(event.observedAt().toInstant()))
                throw DomainException.conflict();
            if (!event.columns().isEmpty()) enrichColumns(workspace, actor, old, event.columns());
            return edge(old);
        }
        var row = new LineageEdgeEntity();
        row.setId(UUID.randomUUID().toString());
        row.setWorkspaceId(workspace);
        row.setEventId(event.eventId());
        row.setSourceId(event.sourceId());
        row.setTargetId(event.targetId());
        row.setSource(event.source());
        row.setObservedAt(event.observedAt().withOffsetSameInstant(java.time.ZoneOffset.UTC));
        row.setColumnLinks(write(event.columns()));
        edges.insert(row);
        catalog.recordEvent(workspace, actor, "LINEAGE_OBSERVED", row.getId(), "接收来源标识明确的资产级血缘事件");
        return edge(row);
    }

    @Override
    @Transaction
    public List<Edge> ingestEvent(String workspace, Actor actor, List<LineageEvent> events) {
        writeAccess.requireOwner(workspace, actor);
        events.stream()
                .flatMap(event -> java.util.stream.Stream.of(event.sourceId(), event.targetId()))
                .distinct()
                .forEach(id -> asset(workspace, id));
        return events.stream().map(event -> persistEdge(workspace, actor, event)).toList();
    }

    @Override
    @Transaction
    public void rememberLineageStart(
            String workspace, Actor actor, LineageRun run, LineageDatasets datasets) {
        writeAccess.requireOwner(workspace, actor);
        lineageRuns.remember(
                workspace, run.id(), run.namespace(), run.job(), run.observedAt(), write(datasets));
    }

    @Override
    public Optional<LineageDatasets> lineageStart(String workspace, LineageRun run) {
        return Optional.ofNullable(
                        lineageRuns.started(
                                workspace, run.id(), run.namespace(), run.job(), run.observedAt()))
                .map(raw -> read(raw, new TypeReference<LineageDatasets>() {}));
    }

    private void enrichColumns(
            String workspace, Actor actor, LineageEdgeEntity row, List<ColumnLink> columns) {
        List<ColumnLink> existing =
                read(row.getColumnLinks(), new TypeReference<List<ColumnLink>>() {});
        if (existing.equals(columns)) return;
        if (!existing.isEmpty()) throw DomainException.conflict();
        String encoded = write(columns);
        if (edges.update(
                        Wrappers.<LineageEdgeEntity>lambdaUpdate()
                                .eq(LineageEdgeEntity::getWorkspaceId, workspace)
                                .eq(LineageEdgeEntity::getId, row.getId())
                                .eq(LineageEdgeEntity::getColumnLinks, row.getColumnLinks())
                                .set(LineageEdgeEntity::getColumnLinks, encoded))
                != 1) throw DomainException.conflict();
        row.setColumnLinks(encoded);
        catalog.recordEvent(
                workspace, actor, "LINEAGE_COLUMNS_OBSERVED", row.getId(), "补充已有关系的列级血缘");
    }

    @Override
    public PageSlice<Edge> lineage(
            String workspace, String asset, String user, boolean owner, int page, int size) {
        var q =
                Wrappers.<LineageEdgeEntity>lambdaQuery()
                        .eq(LineageEdgeEntity::getWorkspaceId, workspace)
                        .and(
                                w ->
                                        w.eq(LineageEdgeEntity::getSourceId, asset)
                                                .or()
                                                .eq(LineageEdgeEntity::getTargetId, asset))
                        .apply(
                                "EXISTS(SELECT 1 FROM cx_asset a WHERE a.id=source_id AND"
                                    + " a.workspace_id={0} AND NOT a.deleted) AND EXISTS(SELECT 1"
                                    + " FROM cx_asset a WHERE a.id=target_id AND a.workspace_id={0}"
                                    + " AND NOT a.deleted)",
                                workspace)
                        .orderByDesc(LineageEdgeEntity::getObservedAt)
                        .orderByAsc(LineageEdgeEntity::getId);
        if (!owner) {
            q.apply(visible("cx_lineage_edge.source_id"), workspace, user);
            q.apply(visible("cx_lineage_edge.target_id"), workspace, user);
        }
        var r = edges.selectPage(new Page<>(page, size), q);
        return new PageSlice<>(
                r.getRecords().stream().map(MybatisGovernanceRepository::edge).toList(),
                r.getTotal(),
                page,
                size);
    }

    private static String write(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot encode metadata");
        }
    }

    private static <T> T read(String value, TypeReference<T> type) {
        try {
            return JSON.readValue(value, type);
        } catch (Exception e) {
            throw new IllegalStateException("Invalid stored metadata");
        }
    }

    private static Profile profile(AssetProfileEntity e) {
        return new Profile(
                e.getId(),
                e.getWorkspaceId(),
                read(e.getTags(), new TypeReference<List<String>>() {}),
                e.getOwnerId(),
                e.getRestricted(),
                e.getStatus(),
                read(e.getMetadata(), new TypeReference<Map<String, Object>>() {}),
                e.getObservedAt() == null ? "" : e.getObservedAt().toString(),
                e.getVersion());
    }

    private static Request request(AccessRequestEntity e) {
        return new Request(
                e.getId(),
                e.getWorkspaceId(),
                e.getAssetId(),
                e.getUserId(),
                Action.valueOf(e.getAction()),
                e.getReason(),
                e.getState(),
                e.getDecision(),
                e.getExpiresAt() == null ? "" : e.getExpiresAt().toString(),
                e.getCreatedAt(),
                e.getVersion());
    }

    private static Grant grant(ResourceGrantEntity e) {
        return new Grant(
                e.getId(),
                e.getWorkspaceId(),
                e.getAssetId(),
                e.getUserId(),
                Action.valueOf(e.getAction()),
                e.getExpiresAt(),
                e.getRevoked(),
                e.getVersion());
    }

    private static Edge edge(LineageEdgeEntity e) {
        return new Edge(
                e.getId(),
                e.getWorkspaceId(),
                e.getEventId(),
                e.getSourceId(),
                e.getTargetId(),
                e.getSource(),
                e.getObservedAt(),
                read(e.getColumnLinks(), new TypeReference<List<ColumnLink>>() {}));
    }
}

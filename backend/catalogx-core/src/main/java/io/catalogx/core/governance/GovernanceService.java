package io.catalogx.core.governance;

import static io.catalogx.core.governance.GovernanceRepository.*;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.workspace.Workspace;

import java.time.OffsetDateTime;
import java.util.*;

public final class GovernanceService {
    private final GovernanceRepository repository;
    private final CatalogRepository catalog;
    private final AccessService access;

    public GovernanceService(
            GovernanceRepository repository, CatalogRepository catalog, AccessService access) {
        this.repository = repository;
        this.catalog = catalog;
        this.access = access;
    }

    private boolean owner(Actor actor, String workspace) {
        return access.requireMember(actor, workspace) == Workspace.Role.OWNER;
    }

    public void require(Actor actor, String workspace, String id, Action action) {
        boolean owner = owner(actor, workspace);
        catalog.asset(workspace, Checks.id(id)).orElseThrow(DomainException::missing);
        boolean legacyWrite =
                action == Action.MANAGE
                        && access.requireMember(actor, workspace).canWrite()
                        && !repository.profile(workspace, id).restricted();
        if (!owner && !legacyWrite && !repository.permitted(workspace, id, actor.id(), action))
            throw DomainException.denied();
    }

    public PageSlice<Asset> search(
            Actor actor, String workspace, String search, int page, int size) {
        boolean owner = owner(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.search(
                workspace, actor.id(), owner, Checks.optionalText(search, 120), page, size);
    }

    public List<Asset> lookup(Actor actor, String workspace, List<String> ids) {
        boolean owner = owner(actor, workspace);
        if (ids == null || ids.size() > 100) throw DomainException.invalid("最多读取 100 项资产");
        return repository.lookup(
                workspace, actor.id(), owner, ids.stream().map(Checks::id).distinct().toList());
    }

    public Profile profile(Actor actor, String workspace, String id) {
        require(actor, workspace, id, Action.VIEW);
        return repository.profile(workspace, id);
    }

    public Profile save(
            Actor actor,
            String workspace,
            String id,
            Long version,
            List<String> tags,
            String owner,
            Boolean restricted,
            String status) {
        access.requireOwner(actor, workspace);
        require(actor, workspace, id, Action.MANAGE);
        if (version == null
                || version < 0
                || restricted == null
                || tags == null
                || tags.size() > 20
                || !Set.of("DRAFT", "CERTIFIED", "DEPRECATED")
                        .contains(status == null ? "" : status))
            throw DomainException.invalid("请提供有效治理信息及版本");
        var clean = tags.stream().map(t -> Checks.text(t, "标签", 60)).distinct().sorted().toList();
        String ownerId = owner == null || owner.isBlank() ? "" : Checks.id(owner);
        if (!ownerId.isEmpty()
                && (catalog.role(workspace, ownerId).isEmpty()
                        || catalog.userById(ownerId).filter(u -> u.enabled()).isEmpty()))
            throw DomainException.invalid("负责人必须是已启用空间成员");
        return repository.saveProfile(
                workspace, actor, id, version, clean, ownerId, restricted, status);
    }

    public Request request(
            Actor actor, String workspace, String asset, Action action, String reason) {
        owner(actor, workspace);
        catalog.asset(workspace, Checks.id(asset)).orElseThrow(DomainException::missing);
        if (action == null) throw DomainException.invalid("请提供申请操作");
        if (action == Action.QUERY || action == Action.EXPORT)
            throw new DomainException(
                    409, "DATA_IDENTITY_NOT_AVAILABLE", "执行服务尚未提供可验证的成员数据身份，暂不接受查询与导出授权申请");
        if (action == Action.MANAGE) access.requireWrite(actor, workspace);
        return repository.request(
                workspace, actor, asset, action, Checks.text(reason, "申请用途", 1000));
    }

    public PageSlice<Request> requests(Actor actor, String workspace, int page, int size) {
        boolean owner = owner(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.requests(workspace, actor.id(), owner, page, size);
    }

    public Request decide(
            Actor actor,
            String workspace,
            String id,
            Long version,
            Boolean approve,
            String decision,
            OffsetDateTime expiry) {
        access.requireOwner(actor, workspace);
        if (version == null
                || version < 0
                || approve == null
                || expiry == null
                || !expiry.isAfter(OffsetDateTime.now())
                || expiry.isAfter(OffsetDateTime.now().plusDays(366)))
            throw DomainException.invalid("请提供版本、决定及一年内的有效截止时间");
        return repository.decide(
                workspace,
                actor,
                Checks.id(id),
                version,
                approve,
                Checks.text(decision, "审批说明", 1000),
                expiry);
    }

    public PageSlice<Grant> grants(Actor actor, String workspace, int page, int size) {
        boolean owner = owner(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.grants(workspace, actor.id(), owner, page, size);
    }

    public Grant revoke(Actor actor, String workspace, String id, Long version) {
        access.requireOwner(actor, workspace);
        if (version == null || version < 0) throw DomainException.invalid("请提供版本");
        return repository.revoke(workspace, actor, Checks.id(id), version);
    }

    public Edge ingest(
            Actor actor,
            String workspace,
            String event,
            String from,
            String to,
            String source,
            OffsetDateTime observed) {
        access.requireOwner(actor, workspace);
        require(actor, workspace, from, Action.MANAGE);
        require(actor, workspace, to, Action.MANAGE);
        if (from.equals(to)
                || observed == null
                || observed.isAfter(OffsetDateTime.now().plusMinutes(5)))
            throw DomainException.invalid("血缘时间或节点无效");
        return repository.ingest(
                workspace,
                actor,
                Checks.text(event, "事件标识", 200),
                from,
                to,
                Checks.text(source, "事件来源", 120),
                observed.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    }

    private record EdgeKey(String source, String target) {}

    public List<Edge> ingestOpenLineage(
            Actor actor,
            String workspace,
            String eventType,
            LineageRun eventRun,
            LineageDatasets datasets) {
        access.requireOwner(actor, workspace);
        String runId;
        try {
            runId = UUID.fromString(eventRun.id()).toString();
        } catch (RuntimeException error) {
            throw DomainException.invalid("OpenLineage runId 须为 UUID");
        }
        var observed = eventRun.observedAt();
        if (!Set.of("START", "RUNNING", "COMPLETE", "ABORT", "FAIL", "OTHER")
                        .contains(eventType == null ? "" : eventType)
                || observed == null
                || observed.isAfter(OffsetDateTime.now().plusMinutes(5)))
            throw DomainException.invalid("OpenLineage 事件类型或时间无效");
        var run =
                new LineageRun(
                        runId,
                        Checks.text(eventRun.namespace(), "作业命名空间", 128),
                        Checks.text(eventRun.job(), "作业名称", 255),
                        observed.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        if (datasets.inputs().size() > 64
                || datasets.outputs().size() > 64
                || (long) datasets.inputs().size() * datasets.outputs().size() > 256)
            throw DomainException.invalid("OpenLineage 事件超出资产关系数量上限");
        if (eventType.equals("START")
                && !datasets.inputs().isEmpty()
                && !datasets.outputs().isEmpty()) {
            datasets.inputs().forEach(GovernanceService::lineageQualifiedName);
            datasets.outputs().forEach(GovernanceService::lineageQualifiedName);
            validateColumns(datasets);
            repository.rememberLineageStart(workspace, actor, run, datasets);
        }
        if (!eventType.equals("COMPLETE")) return List.of();
        if (datasets.inputs().isEmpty() && datasets.outputs().isEmpty())
            datasets = repository.lineageStart(workspace, run).orElse(datasets);
        if (datasets.inputs().isEmpty() || datasets.outputs().isEmpty()) return List.of();
        var inputAssets = lineageAssets(workspace, datasets.inputs());
        var outputAssets = lineageAssets(workspace, datasets.outputs());
        var columns = columns(inputAssets, outputAssets, datasets.columns());
        var sources = new LinkedHashSet<>(inputAssets.values());
        var targets = new LinkedHashSet<>(outputAssets.values());
        List<LineageEvent> events = new ArrayList<>();
        for (String from : sources)
            for (String to : targets) {
                if (from.equals(to)) continue;
                String identity = runId + ":" + from + ":" + to;
                String event =
                        "openlineage:"
                                + UUID.nameUUIDFromBytes(
                                        identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                events.add(
                        new LineageEvent(
                                event,
                                from,
                                to,
                                "OpenLineage",
                                run.observedAt(),
                                columns.getOrDefault(new EdgeKey(from, to), List.of())));
            }
        return repository.ingestEvent(workspace, actor, List.copyOf(events));
    }

    private Map<DatasetRef, String> lineageAssets(String workspace, List<DatasetRef> refs) {
        Map<DatasetRef, String> result = new LinkedHashMap<>();
        for (DatasetRef ref : refs)
            result.computeIfAbsent(ref, key -> lineageAsset(workspace, key));
        return result;
    }

    private static void validateColumns(LineageDatasets datasets) {
        var inputs = new HashSet<>(datasets.inputs());
        var outputs = new HashSet<>(datasets.outputs());
        for (var column : datasets.columns()) {
            if (!inputs.contains(column.input()) || !outputs.contains(column.output()))
                throw DomainException.invalid("列级血缘引用的数据集不在本次事件的输入或输出中");
            columnName(column.sourceColumn());
            columnName(column.targetColumn());
        }
    }

    private static Map<EdgeKey, List<ColumnLink>> columns(
            Map<DatasetRef, String> inputs,
            Map<DatasetRef, String> outputs,
            List<ColumnDependency> dependencies) {
        if (dependencies.size() > 1024) throw DomainException.invalid("列级血缘关系超出上限");
        Map<EdgeKey, Set<ColumnLink>> grouped = new HashMap<>();
        for (var dependency : dependencies) {
            String source = inputs.get(dependency.input());
            String target = outputs.get(dependency.output());
            if (source == null || target == null)
                throw DomainException.invalid("列级血缘引用的数据集不在本次事件的输入或输出中");
            grouped.computeIfAbsent(new EdgeKey(source, target), ignored -> new HashSet<>())
                    .add(
                            new ColumnLink(
                                    columnName(dependency.sourceColumn()),
                                    columnName(dependency.targetColumn())));
        }
        Map<EdgeKey, List<ColumnLink>> result = new HashMap<>();
        grouped.forEach(
                (key, links) ->
                        result.put(
                                key,
                                links.stream()
                                        .sorted(
                                                Comparator.comparing(ColumnLink::sourceColumn)
                                                        .thenComparing(ColumnLink::targetColumn))
                                        .toList()));
        return result;
    }

    private static String columnName(String value) {
        if (value == null
                || value.isBlank()
                || value.length() > 255
                || value.chars().anyMatch(Character::isISOControl))
            throw DomainException.invalid("列级血缘包含无效字段名");
        return value;
    }

    private String lineageAsset(String workspace, DatasetRef ref) {
        String qualified = lineageQualifiedName(ref);
        return catalog.assetByQualifiedName(workspace, qualified)
                .or(() -> catalog.assetByQualifiedName(workspace, "view:" + qualified))
                .orElseThrow(
                        () ->
                                new DomainException(
                                        422, "LINEAGE_ASSET_UNREGISTERED", "事件中的数据集尚未登记到当前工作空间"))
                .id();
    }

    private static String lineageQualifiedName(DatasetRef ref) {
        return Checks.text(
                Checks.text(ref.namespace(), "数据集命名空间", 128)
                        + "."
                        + Checks.text(ref.name(), "数据集名称", 255),
                "数据集完整名称",
                255);
    }

    public PageSlice<Edge> lineage(Actor actor, String workspace, String id, int page, int size) {
        require(actor, workspace, id, Action.VIEW);
        AssetService.requirePage(page, size);
        return repository.lineage(workspace, id, actor.id(), owner(actor, workspace), page, size);
    }
}

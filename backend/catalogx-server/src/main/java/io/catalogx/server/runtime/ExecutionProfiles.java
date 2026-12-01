package io.catalogx.server.runtime;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.*;
import io.catalogx.core.connections.ConnectionService;
import io.catalogx.core.execution.ExecutionRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.server.runtime.plans.CatalogPlanDialect;
import io.catalogx.server.runtime.plans.MySqlCatalogPlan;
import io.catalogx.server.runtime.plans.PostgreSqlCatalogPlan;
import io.catalogx.spi.*;

import java.net.URI;
import java.time.Duration;
import java.util.*;

public final class ExecutionProfiles {
    private final ExecutionRepository repository;
    private final AccessService access;
    private final ConnectionService connections;
    private final ConnectionRuntime runtime;
    private final Map<String, CatalogPlanDialect> dialects;
    private final boolean initializationEnabled;

    public ExecutionProfiles(
            ExecutionRepository repository,
            AccessService access,
            ConnectionService connections,
            ConnectionRuntime runtime,
            String sourceHosts,
            boolean initializationEnabled) {
        this(repository, access, connections, runtime, sourceHosts, initializationEnabled, false);
    }

    public ExecutionProfiles(
            ExecutionRepository repository,
            AccessService access,
            ConnectionService connections,
            ConnectionRuntime runtime,
            String sourceHosts,
            boolean initializationEnabled,
            boolean requireSourceTls) {
        this(
                repository,
                access,
                connections,
                runtime,
                initializationEnabled,
                List.of(
                        new PostgreSqlCatalogPlan(sourceHosts, requireSourceTls),
                        new MySqlCatalogPlan(sourceHosts, requireSourceTls)));
    }

    public ExecutionProfiles(
            ExecutionRepository repository,
            AccessService access,
            ConnectionService connections,
            ConnectionRuntime runtime,
            boolean initializationEnabled,
            List<CatalogPlanDialect> dialects) {
        this.repository = repository;
        this.access = access;
        this.connections = connections;
        this.runtime = runtime;
        this.initializationEnabled = initializationEnabled;
        Map<String, CatalogPlanDialect> registered = new HashMap<>();
        for (CatalogPlanDialect dialect : List.copyOf(dialects)) {
            if (registered.putIfAbsent(dialect.provider(), dialect) != null)
                throw new IllegalArgumentException(
                        "Duplicate catalog plan dialect: " + dialect.provider());
        }
        this.dialects = Map.copyOf(registered);
    }

    public void authorize(Actor actor, String workspace) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
    }

    public PageSlice<ExecutionRepository.Profile> list(
            Actor actor, String workspace, int page, int size) {
        authorize(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.profiles(workspace, page, size);
    }

    public ExecutionRepository.Profile profile(Actor actor, String workspace, String id) {
        authorize(actor, workspace);
        return repository.profile(workspace, Checks.id(id)).orElseThrow(DomainException::missing);
    }

    public ExecutionRepository.Profile create(
            Actor actor,
            String workspace,
            String name,
            String catalogId,
            String queryId,
            String metalake,
            String catalog,
            String alias) {
        return create(actor, workspace, name, catalogId, queryId, metalake, catalog, alias, "");
    }

    public ExecutionRepository.Profile create(
            Actor actor,
            String workspace,
            String name,
            String catalogId,
            String queryId,
            String metalake,
            String catalog,
            String alias,
            String sourceSchema) {
        authorize(actor, workspace);
        var source = connections.stored(actor, workspace, Checks.id(catalogId)).connection();
        var query = connections.stored(actor, workspace, Checks.id(queryId)).connection();
        if (!source.provider().equals("gravitino")
                || !query.provider().equals("swanlake")
                || !source.enabled()
                || !query.enabled()) throw DomainException.invalid("请提供已启用的目录连接与查询连接");
        if (!Objects.equals(metalake, source.scopeMetalake())
                || !Objects.equals(catalog, source.scopeCatalog())
                || metalake == null
                || metalake.isBlank()
                || catalog == null
                || catalog.isBlank()) throw DomainException.denied();
        alias = identifier(alias, "查询别名");
        sourceSchema = Checks.optionalText(sourceSchema, 128);
        Plan plan = plan(actor, workspace, catalogId, metalake, catalog, alias, sourceSchema);
        return repository.createProfile(
                new ExecutionRepository.Profile(
                        UUID.randomUUID().toString(),
                        workspace,
                        Checks.text(name, "配置名称", 120),
                        catalogId,
                        queryId,
                        metalake,
                        catalog,
                        alias,
                        plan.sql(),
                        "DRAFT",
                        "",
                        0,
                        source.version(),
                        query.version(),
                        false,
                        plan.sourceProvider(),
                        sourceSchema),
                actor);
    }

    private static String identifier(String text, String label) {
        String value = Checks.text(text, label, 128);
        if (!value.matches("[A-Za-z_][A-Za-z0-9_.-]{0,127}"))
            throw DomainException.invalid(label + "须使用字母、数字、下划线、点或短横线");
        return value;
    }

    private record Plan(String sql, String sourceProvider) {}

    private Plan plan(
            Actor actor,
            String workspace,
            String connection,
            String metalake,
            String catalog,
            String alias,
            String sourceSchema) {
        try (var lease = runtime.acquire(actor, workspace, connection)) {
            if (!(lease.provider() instanceof MetadataProvider metadata))
                throw DomainException.invalid("目录插件不支持管理协议");
            var reply =
                    metadata.invoke(
                            new MetadataProvider.Request(
                                    "loadCatalog",
                                    Map.of("metalake", metalake, "catalog", catalog),
                                    Map.of(),
                                    null));
            if (!(reply.document().get("catalog") instanceof Map<?, ?> document)
                    || !(document.get("provider") instanceof String provider)
                    || !(document.get("properties") instanceof Map<?, ?> properties))
                throw DomainException.invalid("来源目录配置不完整");
            CatalogPlanDialect dialect = dialects.get(provider);
            if (dialect == null) throw DomainException.invalid("当前自动挂载不支持此来源目录类型");
            return new Plan(
                    dialect.readOnlyPlan(
                            metadata,
                            new CatalogPlanDialect.Source(
                                    metalake, catalog, properties, alias, sourceSchema)),
                    provider);
        } catch (ProviderException error) {
            throw new DomainException(503, "CATALOG_UNAVAILABLE", "读取目录配置失败，未生成挂载计划");
        }
    }

    public void current(Actor actor, String workspace, ExecutionRepository.Profile profile) {
        authorize(actor, workspace);
        CatalogPlanDialect dialect = dialects.get(profile.sourceProvider());
        if (dialect == null) throw new DomainException(409, "CATALOG_PLAN_CHANGED", "来源目录的自动挂载已停用");
        dialect.validateStoredPlan(
                new CatalogPlanDialect.Source(
                        profile.metalake(),
                        profile.catalog(),
                        Map.of(),
                        profile.queryCatalog(),
                        profile.sourceSchema()),
                profile.plan());
        var source =
                connections.stored(actor, workspace, profile.catalogConnectionId()).connection();
        var query = connections.stored(actor, workspace, profile.queryConnectionId()).connection();
        if (!source.enabled()
                || !query.enabled()
                || source.version() != profile.catalogRevision()
                || query.version() != profile.queryRevision())
            throw new DomainException(409, "EXECUTION_PROFILE_STALE", "连接已变更，请重新生成和验证执行配置");
    }

    public ExecutionRepository.Profile ready(
            Actor actor, String workspace, String id, long expectedVersion) {
        var p = profile(actor, workspace, id);
        if (!p.state().equals("READY") || p.version() != expectedVersion)
            throw new DomainException(409, "EXECUTION_PROFILE_NOT_READY", "执行配置未就绪或已被撤销");
        current(actor, workspace, p);
        return p;
    }

    public ExecutionRepository.Profile apply(
            Actor actor, String workspace, String id, Long version) {
        authorize(actor, workspace);
        if (!initializationEnabled)
            throw new DomainException(
                    503,
                    "SESSION_INITIALIZATION_DISABLED",
                    "部署须先确认 SwanLake 的连接级会话、来源扩展与只读身份，再启用会话初始化");
        var p = profile(actor, workspace, id);
        if (version == null
                || version != p.version()
                || !Set.of("DRAFT", "FAILED", "UNKNOWN", "READY").contains(p.state()))
            throw DomainException.conflict();
        current(actor, workspace, p);
        var currentPlan =
                plan(
                        actor,
                        workspace,
                        p.catalogConnectionId(),
                        p.metalake(),
                        p.catalog(),
                        p.queryCatalog(),
                        p.sourceSchema());
        if (!currentPlan.sql().equals(p.plan())
                || !currentPlan.sourceProvider().equals(p.sourceProvider()))
            throw new DomainException(409, "CATALOG_PLAN_CHANGED", "来源配置已变更，请重新生成计划");
        var applying =
                repository.transitionProfile(
                        workspace, id, actor, version, p.state(), "APPLYING", "");
        try (var lease = runtime.acquire(actor, workspace, p.queryConnectionId())) {
            if (!(lease.provider() instanceof QueryProvider query))
                throw new ProviderException("查询插件不可用");
            String scope = "validate-" + UUID.randomUUID();
            try {
                query.stream(
                        scope,
                        new QueryProvider.StreamRequest(
                                "SELECT table_name FROM information_schema.tables WHERE"
                                        + " table_catalog='"
                                        + p.queryCatalog()
                                        + "' LIMIT 1",
                                List.of(p.plan()),
                                1,
                                65536,
                                1,
                                Duration.ofSeconds(15)),
                        new QueryCancellation(),
                        new QueryProvider.BatchConsumer() {
                            public void columns(List<QueryProvider.Column> columns) {
                                if (columns.size() != 1
                                        || !columns.get(0).name().equalsIgnoreCase("table_name"))
                                    throw new ProviderException("目录验证结构不匹配");
                            }

                            public void rows(List<List<String>> rows) {}
                        });
            } finally {
                query.closeScope(scope);
            }
            current(actor, workspace, p);
            return repository.transitionProfile(
                    workspace,
                    id,
                    actor,
                    applying.version(),
                    "APPLYING",
                    "READY",
                    "新会话已建立只读目录；每次执行重新初始化，普通成员 SQL 保持关闭");
        } catch (RuntimeException error) {
            repository.transitionProfile(
                    workspace,
                    id,
                    actor,
                    applying.version(),
                    "APPLYING",
                    "FAILED",
                    "会话验证未完成；仅会话本地挂载，无源数据写入。请核对扩展、身份与网络后手动重试");
            throw new DomainException(503, "MOUNT_VALIDATION_FAILED", "挂载验证失败，请核对执行配置后手动重试");
        }
    }

    public record Preview(String sql, String profileId, String assetId) {}

    public Optional<String> completionTable(
            ExecutionRepository.Profile profile, String schema, String table) {
        var dialect = dialects.get(profile.sourceProvider());
        if (dialect == null) return Optional.empty();
        try {
            return Optional.of(
                    String.join(
                            ".",
                            dialect.tablePath(
                                    profile.queryCatalog(),
                                    profile.sourceSchema(),
                                    schema,
                                    table)));
        } catch (DomainException error) {
            if (error.status() == 400) return Optional.empty();
            throw error;
        }
    }

    String semanticTable(ExecutionRepository.Profile profile, String schema, String table) {
        var dialect = dialects.get(profile.sourceProvider());
        if (dialect == null) throw DomainException.invalid("此执行配置的来源方言不可用");
        return dialect.previewTable(profile.queryCatalog(), profile.sourceSchema(), schema, table);
    }

    public Preview preview(
            Actor actor, String workspace, String profileId, io.catalogx.core.assets.Asset asset) {
        var profile = profile(actor, workspace, profileId);
        ready(actor, workspace, profile.id(), profile.version());
        if (!"TABLE".equals(asset.kind())) throw DomainException.invalid("仅数据表可生成预览");
        URI uri;
        try {
            uri = URI.create(asset.source());
        } catch (IllegalArgumentException e) {
            throw DomainException.invalid("资产来源格式无效");
        }
        if (!"gravitino+instance".equals(uri.getScheme())
                || !profile.catalogConnectionId().equals(uri.getHost())
                || uri.getQuery() != null
                || uri.getFragment() != null) throw DomainException.invalid("此资产不属于选定执行配置的来源");
        String[] segments = uri.getRawPath().split("/", -1);
        if (segments.length != 6) throw DomainException.invalid("资产来源格式无效");
        var parts =
                java.util.Arrays.stream(segments)
                        .map(
                                value ->
                                        java.net.URLDecoder.decode(
                                                value, java.nio.charset.StandardCharsets.UTF_8))
                        .toList();
        if (!parts.get(1).equals(profile.metalake())
                || !parts.get(2).equals(profile.catalog())
                || !parts.get(4).equals("table")
                || parts.get(3).isEmpty()
                || parts.get(5).isEmpty()) throw DomainException.invalid("资产与执行配置的目录范围不匹配");
        CatalogPlanDialect dialect = dialects.get(profile.sourceProvider());
        if (dialect == null) throw DomainException.invalid("此执行配置的来源方言不可用");
        return new Preview(
                "SELECT * FROM "
                        + dialect.previewTable(
                                profile.queryCatalog(),
                                profile.sourceSchema(),
                                parts.get(3),
                                parts.get(5))
                        + " LIMIT 100",
                profile.id(),
                asset.id());
    }

    public ExecutionRepository.Profile revoke(
            Actor actor, String workspace, String id, Long version) {
        var p = profile(actor, workspace, id);
        if (version == null || version != p.version() || p.state().equals("REVOKED"))
            throw DomainException.conflict();
        return repository.transitionProfile(
                workspace, id, actor, version, p.state(), "REVOKED", "已撤销；后续查询与结果读取被拒绝");
    }

    public ConnectionRuntime.Lease acquire(
            Actor actor, String workspace, ExecutionRepository.Profile profile) {
        current(actor, workspace, profile);
        return runtime.acquire(actor, workspace, profile.queryConnectionId());
    }
}

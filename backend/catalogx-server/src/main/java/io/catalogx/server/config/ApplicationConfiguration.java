package io.catalogx.server.config;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.analysis.AnalysisRepository;
import io.catalogx.core.analysis.AnalysisService;
import io.catalogx.core.assets.AssetService;
import io.catalogx.core.assets.CatalogImportService;
import io.catalogx.core.assets.MetadataService;
import io.catalogx.core.identity.AccountService;
import io.catalogx.core.identity.PasswordHasher;
import io.catalogx.core.workspace.WorkspaceService;
import io.catalogx.server.runtime.DefaultProviderRegistry;
import io.catalogx.server.runtime.QueryService;
import io.catalogx.spi.ProviderRegistry;

import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;

@Configuration
public class ApplicationConfiguration {
    @Bean
    public io.catalogx.server.security.LineageCollectorIdentity lineageCollectorIdentity() {
        var cfg = org.noear.solon.Solon.cfg();
        return new io.catalogx.server.security.LineageCollectorIdentity(
                cfg.get("catalogx.lineage.collector.workspace", ""),
                cfg.get("catalogx.lineage.collector.owner", ""),
                cfg.get("catalogx.lineage.collector.tokenSha256", ""));
    }

    @Bean
    public io.catalogx.core.sync.SyncService syncService(
            io.catalogx.core.sync.SyncRepository repository, AccessService access) {
        return new io.catalogx.core.sync.SyncService(repository, access);
    }

    @Bean
    public io.catalogx.server.runtime.CatalogSyncCoordinator syncCoordinator(
            io.catalogx.core.sync.SyncRepository repository,
            io.catalogx.core.sync.SyncService service,
            CatalogRepository catalog,
            CatalogImportService discovery,
            io.catalogx.server.runtime.StagedCatalogSync staged) {
        return new io.catalogx.server.runtime.CatalogSyncCoordinator(
                repository,
                service,
                catalog,
                discovery,
                org.noear.solon.Solon.cfg().getBool("catalogx.sync.schedulerEnabled", true),
                staged);
    }

    @Bean
    public io.catalogx.server.operations.RuntimeMaintenance maintenance(
            io.catalogx.core.operations.LifecycleRepository repository,
            io.catalogx.server.operations.RuntimeMetrics metrics) {
        var cfg = org.noear.solon.Solon.cfg();
        return new io.catalogx.server.operations.RuntimeMaintenance(
                repository,
                metrics,
                cfg.getInt("catalogx.retention.historyDays", 30),
                cfg.getInt("catalogx.retention.auditDays", 365),
                cfg.getBool("catalogx.maintenance.enabled", true));
    }

    @Bean
    public io.catalogx.core.connections.SecretBox secretBox() {
        return new io.catalogx.infrastructure.security.AesGcmSecretBox(
                org.noear.solon.Solon.cfg().get("catalogx.secrets.masterKey", ""));
    }

    @Bean
    public io.catalogx.core.connections.ConnectionService connectionService(
            io.catalogx.core.connections.ConnectionRepository repository,
            io.catalogx.core.connections.SecretBox secrets,
            AccessService access,
            io.catalogx.spi.ProviderRegistry providers) {
        return new io.catalogx.core.connections.ConnectionService(
                repository,
                secrets,
                access,
                providers,
                org.noear.solon.Solon.cfg()
                        .get(
                                "catalogx.connections.allowedHosts",
                                "localhost,127.0.0.1,gravitino,swanlake"),
                org.noear.solon.Solon.cfg()
                                .get("catalogx.environment", "development")
                                .equals("production")
                        && !org.noear.solon.Solon.cfg()
                                .getBool("catalogx.security.privateNetworkPlaintext", false));
    }

    @Bean
    public io.catalogx.server.runtime.ConnectionRuntime connectionRuntime(
            io.catalogx.core.connections.ConnectionService service, ProviderRegistry registry) {
        return new io.catalogx.server.runtime.ConnectionRuntime(service, registry);
    }

    @Bean
    public io.catalogx.core.execution.ExecutionBudget executionBudget() {
        var cfg = org.noear.solon.Solon.cfg();
        var d = io.catalogx.core.execution.ExecutionBudget.defaults();
        return new io.catalogx.core.execution.ExecutionBudget(
                cfg.getInt("catalogx.execution.concurrency", d.concurrency()),
                cfg.getInt("catalogx.execution.queue", d.queue()),
                cfg.getInt("catalogx.execution.timeoutSeconds", d.timeoutSeconds()),
                cfg.getInt("catalogx.execution.previewRows", d.previewRows()),
                cfg.getLong("catalogx.execution.previewBytes", d.previewBytes()),
                cfg.getLong("catalogx.execution.exportRows", d.exportRows()),
                cfg.getLong("catalogx.execution.exportBytes", d.exportBytes()),
                cfg.getInt("catalogx.execution.batchRows", d.batchRows()),
                cfg.getInt("catalogx.execution.retentionHours", d.retentionHours()),
                cfg.getInt("catalogx.execution.diskArtifacts", d.diskArtifacts()));
    }

    @Bean
    public io.catalogx.core.execution.ResultStore resultStore() {
        return new io.catalogx.infrastructure.results.LocalResultStore(
                java.nio.file.Path.of(
                        org.noear.solon.Solon.cfg()
                                .get("catalogx.results.directory", "local-data/results")));
    }

    @Bean
    public io.catalogx.server.runtime.ExecutionProfiles executionProfiles(
            io.catalogx.core.execution.ExecutionRepository repository,
            AccessService access,
            io.catalogx.core.connections.ConnectionService connections,
            io.catalogx.server.runtime.ConnectionRuntime runtime) {
        var cfg = org.noear.solon.Solon.cfg();
        boolean production = cfg.get("catalogx.environment", "development").equals("production");
        boolean requireSourceTls =
                production && !cfg.getBool("catalogx.security.privateNetworkPlaintext", false);
        String sourceHosts = cfg.get("catalogx.execution.sourceHosts", "localhost,127.0.0.1,db");
        var dialects =
                new java.util.ArrayList<io.catalogx.server.runtime.plans.CatalogPlanDialect>();
        dialects.add(
                new io.catalogx.server.runtime.plans.PostgreSqlCatalogPlan(
                        sourceHosts, requireSourceTls));
        dialects.add(
                new io.catalogx.server.runtime.plans.MySqlCatalogPlan(
                        sourceHosts, requireSourceTls));
        String icebergEndpoint = cfg.get("catalogx.execution.iceberg.endpoint", "");
        String icebergMetalake = cfg.get("catalogx.execution.iceberg.metalake", "");
        String icebergCatalog = cfg.get("catalogx.execution.iceberg.catalog", "");
        if (!(icebergEndpoint.isBlank() && icebergMetalake.isBlank() && icebergCatalog.isBlank())) {
            if (production)
                throw new IllegalArgumentException(
                        "Anonymous Iceberg execution requires a development deployment");
            dialects.add(
                    new io.catalogx.server.runtime.plans.IcebergCatalogPlan(
                            icebergEndpoint,
                            icebergMetalake,
                            icebergCatalog,
                            cfg.get("catalogx.execution.iceberg.accessDelegation", "none")));
        }
        return new io.catalogx.server.runtime.ExecutionProfiles(
                repository,
                access,
                connections,
                runtime,
                cfg.getBool("catalogx.execution.initializationEnabled", false),
                dialects);
    }

    @Bean
    public io.catalogx.server.runtime.ManagedQueryService managedQueries(
            io.catalogx.core.execution.ExecutionRepository repository,
            io.catalogx.server.runtime.ExecutionProfiles profiles,
            CatalogRepository identities,
            io.catalogx.core.execution.ResultStore store,
            io.catalogx.core.execution.ExecutionBudget budget,
            io.catalogx.server.operations.RuntimeMetrics metrics) {
        return new io.catalogx.server.runtime.ManagedQueryService(
                repository, profiles, identities, store, budget, metrics);
    }

    @Bean
    public io.catalogx.server.runtime.SemanticModelClient semanticModelClient() {
        var cfg = org.noear.solon.Solon.cfg();
        return new io.catalogx.server.runtime.SemanticModelClient(
                cfg.get("catalogx.semantic.agent.endpoint", ""),
                cfg.get("catalogx.semantic.agent.model", ""),
                cfg.get("catalogx.semantic.agent.token", ""),
                cfg.get("catalogx.environment", "development").equals("production"));
    }

    @Bean
    public io.catalogx.server.runtime.LanceSearchService lanceSearch(
            CatalogRepository catalog,
            AccessService access,
            io.catalogx.core.connections.ConnectionService connections,
            io.catalogx.server.runtime.ConnectionRuntime runtime) {
        var cfg = org.noear.solon.Solon.cfg();
        return new io.catalogx.server.runtime.LanceSearchService(
                catalog,
                access,
                connections,
                runtime,
                cfg.get("catalogx.lance.worker", ""),
                cfg.get("catalogx.lance.workspace", ""),
                cfg.get("catalogx.lance.connection", ""),
                cfg.get("catalogx.lance.token", ""),
                cfg.get("catalogx.environment", "development").equals("production"));
    }

    @Bean
    public io.catalogx.server.runtime.CatalogEntityService catalogEntities(
            io.catalogx.server.runtime.ConnectionRuntime runtime,
            io.catalogx.infrastructure.persistence.mybatisplus.repository.CatalogRegistrationWriter
                    writer) {
        return new io.catalogx.server.runtime.CatalogEntityService(runtime, writer);
    }

    @Bean
    public io.catalogx.core.governance.GovernanceService governance(
            io.catalogx.core.governance.GovernanceRepository repository,
            CatalogRepository catalog,
            AccessService access) {
        return new io.catalogx.core.governance.GovernanceService(repository, catalog, access);
    }

    @Bean
    public io.catalogx.core.analysis.CollaborationService collaboration(
            io.catalogx.core.analysis.AnalysisCollaboration repository, AccessService access) {
        return new io.catalogx.core.analysis.CollaborationService(repository, access);
    }

    @Bean
    public io.catalogx.server.runtime.StagedCatalogSync stagedSync(
            io.catalogx.core.sync.StagedSyncRepository repository,
            io.catalogx.core.sync.SyncRepository sync,
            io.catalogx.core.sync.SyncService service,
            CatalogRepository catalog,
            io.catalogx.core.connections.ConnectionService connections,
            io.catalogx.server.runtime.ConnectionRuntime runtime,
            io.catalogx.server.operations.RuntimeMetrics metrics) {
        return new io.catalogx.server.runtime.StagedCatalogSync(
                repository, sync, service, catalog, connections, runtime, metrics);
    }

    @Bean
    public AnalysisService analyses(AnalysisRepository repository, AccessService access) {
        return new AnalysisService(repository, access);
    }

    @Bean
    public MetadataService metadata(
            ProviderRegistry providers, AccessService access, AnalysisRepository repository) {
        return new MetadataService(providers, access, repository);
    }

    @Bean
    public CatalogImportService discovery(
            ProviderRegistry providers, AccessService access, CatalogRepository repository) {
        return new CatalogImportService(providers, access, repository);
    }

    @Bean
    public QueryService queries(
            ProviderRegistry providers,
            AccessService access,
            AnalysisRepository repository,
            CatalogRepository identities) {
        return new QueryService(providers, access, repository, identities);
    }

    @Bean
    public ProviderRegistry providers() {
        return new DefaultProviderRegistry();
    }

    @Bean
    public AccessService access(CatalogRepository repository) {
        return new AccessService(repository);
    }

    @Bean
    public AccountService accounts(
            CatalogRepository repository,
            PasswordHasher passwords,
            AccessService access,
            io.catalogx.core.identity.AccountSessions sessions) {
        return new AccountService(repository, passwords, access, sessions);
    }

    @Bean
    public io.catalogx.core.identity.AccountSessions accountSessions(
            QueryService queries,
            io.catalogx.server.runtime.CatalogSyncCoordinator sync,
            io.catalogx.server.runtime.ManagedQueryService managed) {
        return (id, revision) -> {
            try {
                queries.revokeActor(id, revision);
            } finally {
                try {
                    sync.revokeActor(id, revision);
                } finally {
                    managed.revokeActor(id, revision);
                }
            }
        };
    }

    @Bean
    public AssetService assets(
            CatalogRepository repository,
            AccessService access,
            io.catalogx.core.governance.GovernanceService governance) {
        return new AssetService(repository, access, governance);
    }

    @Bean
    public WorkspaceService workspaces(
            CatalogRepository repository,
            AccessService access,
            QueryService queries,
            io.catalogx.server.runtime.ManagedQueryService managed,
            io.catalogx.server.runtime.CatalogSyncCoordinator sync) {
        return new WorkspaceService(
                repository,
                access,
                (workspace, user) -> {
                    try {
                        queries.revokeWorkspace(workspace, user);
                    } finally {
                        try {
                            managed.revokeWorkspace(workspace, user);
                        } finally {
                            sync.revokeWorkspace(workspace, user);
                        }
                    }
                });
    }
}

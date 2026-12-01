package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.access.AccessService;
import io.catalogx.core.execution.*;
import io.catalogx.infrastructure.persistence.DatabaseConfiguration;
import io.catalogx.server.operations.*;
import io.catalogx.server.runtime.*;
import io.catalogx.server.security.*;

import org.noear.solon.Solon;
import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

@Controller
@Mapping("/api/v1/operations")
@SaCheckLogin
public class OperationsController {
    @Inject private CurrentRequest request;
    @Inject private AccessService access;
    @Inject private DatabaseConfiguration database;
    @Inject private ManagedQueryService queries;
    @Inject private QueryService legacy;
    @Inject private StagedCatalogSync staged;
    @Inject private CatalogSyncCoordinator sync;
    @Inject private RuntimeMetrics metrics;
    @Inject private RuntimeMaintenance maintenance;
    @Inject private OidcConfiguration oidc;
    @Inject private ResultStore store;
    @Inject private io.catalogx.spi.ProviderRegistry providers;

    public record Status(
            String version,
            String environment,
            boolean controlPlaneReady,
            ResultStore.StorageStatus storage,
            ExecutionBudget budgets,
            Map<String, Integer> queries,
            boolean scanBusy,
            int historyDays,
            int auditDays,
            boolean oidcEnabled) {}

    private void authorize() {
        access.requireAdministrator(request.actor());
    }

    @Get
    @Mapping("/status")
    public Status status() {
        authorize();
        return snapshot();
    }

    private Status snapshot() {
        return new Status(
                Solon.cfg().get("catalogx.version", "0.5.0-SNAPSHOT"),
                Solon.cfg().get("catalogx.environment", "development"),
                database.ready(),
                store.status(),
                queries.budget(),
                queries.metrics(),
                sync.busy(),
                maintenance.historyDays(),
                maintenance.auditDays(),
                oidc.enabled());
    }

    @Get
    @Mapping("/query-engine")
    public io.catalogx.spi.QueryProvider.EngineSnapshot queryEngine() {
        authorize();
        try {
            var provider = providers.find("swanlake").orElse(null);
            if (provider instanceof io.catalogx.spi.QueryProvider engine) {
                var snapshot = engine.engineSnapshot();
                if (snapshot.isPresent()) return snapshot.get();
            }
        } catch (io.catalogx.spi.ProviderException error) {
            throw new io.catalogx.core.DomainException(
                    503, "ENGINE_METRICS_UNAVAILABLE", "查询引擎未返回可用指标");
        }
        throw new io.catalogx.core.DomainException(
                503, "ENGINE_METRICS_UNCONFIGURED", "未配置默认查询引擎的运行指标");
    }

    @Get
    @Mapping("/metrics")
    public void metrics(Context context) {
        authorize();
        context.contentType("text/plain; version=0.0.4; charset=utf-8");
        context.output(text());
    }

    private String text() {
        var status = snapshot();
        var runtime = Runtime.getRuntime();
        StringBuilder out = new StringBuilder(metrics.prometheus());
        out.append("catalogx_control_plane_ready ")
                .append(status.controlPlaneReady() ? 1 : 0)
                .append('\n');
        out.append("catalogx_result_storage_available ")
                .append(status.storage().available() ? 1 : 0)
                .append('\n');
        out.append("catalogx_result_storage_bytes ")
                .append(status.storage().usedBytes())
                .append('\n');
        out.append("catalogx_result_storage_free_bytes ")
                .append(status.storage().freeBytes())
                .append('\n');
        out.append("catalogx_result_artifacts ").append(status.storage().artifacts()).append('\n');
        out.append("catalogx_jvm_heap_used_bytes ")
                .append(runtime.totalMemory() - runtime.freeMemory())
                .append('\n');
        out.append("catalogx_jvm_heap_max_bytes ").append(runtime.maxMemory()).append('\n');
        out.append("catalogx_jvm_threads ")
                .append(java.lang.management.ManagementFactory.getThreadMXBean().getThreadCount())
                .append('\n');
        out.append("catalogx_staged_scan_active ").append(staged.busy() ? 1 : 0).append('\n');
        for (var entry : queries.metrics().entrySet())
            out.append("catalogx_execution_")
                    .append(entry.getKey())
                    .append(' ')
                    .append(entry.getValue())
                    .append('\n');
        for (var entry : legacy.metrics().entrySet())
            out.append("catalogx_preview_")
                    .append(entry.getKey())
                    .append(' ')
                    .append(entry.getValue())
                    .append('\n');
        return out.toString();
    }

    @Get
    @Mapping("/diagnostics")
    public void diagnostics(Context context) throws IOException {
        authorize();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.putNextEntry(new ZipEntry("status.json"));
            zip.write(
                    new com.fasterxml.jackson.databind.ObjectMapper()
                            .writeValueAsBytes(snapshot()));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("metrics.prom"));
            zip.write(text().getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write(
                    "CatalogX diagnostics omit credentials, tokens, SQL, data rows, environment dumps and personal audit records. Health and counters reflect collection time.\n"
                            .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        context.contentType("application/zip");
        context.headerSet(
                "Content-Disposition", "attachment; filename=\"catalogx-diagnostics.zip\"");
        context.output(bytes.toByteArray());
    }
}

package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.sync.*;
import io.catalogx.server.runtime.CatalogSyncCoordinator;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.util.*;

@Controller
@Mapping("/api/v1/sync")
@SaCheckLogin
public class SyncController {
    @Inject private SyncService service;
    @Inject private CatalogSyncCoordinator coordinator;
    @Inject private CurrentRequest request;
    @Inject private io.catalogx.server.runtime.StagedCatalogSync staged;
    @Inject private io.catalogx.core.governance.GovernanceService governance;

    private static int page(Integer p) {
        return p == null ? 1 : p;
    }

    private static int size(Integer s) {
        return s == null ? 20 : s;
    }

    @Get
    @Mapping("/tasks")
    public PageSlice<SyncRepository.Task> tasks(Integer page, Integer size) {
        return service.tasks(request.actor(), request.workspace(), page(page), size(size));
    }

    @Post
    @Mapping("/tasks")
    public SyncRepository.Task create(Context context) {
        var input = RequestBody.read(context, Input.class);
        var result = save(input, null);
        context.status(201);
        return result;
    }

    @Put
    @Mapping("/tasks/{id}")
    public SyncRepository.Task update(Context context, String id) {
        return save(RequestBody.read(context, Input.class), id);
    }

    private SyncRepository.Task save(Input input, String id) {
        if (input.intervalSeconds() == null || input.enabled() == null)
            throw io.catalogx.core.DomainException.invalid("请提供扫描周期与启用状态");
        return service.save(
                request.actor(),
                request.workspace(),
                id,
                input.version(),
                input.name(),
                input.metalake(),
                input.catalog(),
                input.schema(),
                input.kinds(),
                input.intervalSeconds(),
                input.enabled());
    }

    @Delete
    @Mapping("/tasks/{id}")
    public Object delete(String id, Long version) {
        service.delete(request.actor(), request.workspace(), id, version);
        return Map.of("deleted", true);
    }

    @Post
    @Mapping("/tasks/{id}/runs")
    public SyncRepository.Run start(Context context, String id) {
        var run = coordinator.start(request.actor(), request.workspace(), id);
        context.status(202);
        return run;
    }

    @Get
    @Mapping("/runs")
    public PageSlice<SyncRepository.Run> runs(String taskId, Integer page, Integer size) {
        return service.runs(request.actor(), request.workspace(), taskId, page(page), size(size));
    }

    @Get
    @Mapping("/runs/{id}")
    public SyncRepository.Run run(String id) {
        return service.run(request.actor(), request.workspace(), id);
    }

    @Get
    @Mapping("/runs/{id}/changes")
    public PageSlice<SyncRepository.Change> changes(
            String id, Integer page, Integer size, String action) {
        return service.changes(
                request.actor(), request.workspace(), id, page(page), size(size), action);
    }

    @Post
    @Mapping("/runs/{id}/apply")
    public SyncRepository.Run apply(String id) {
        return staged.staged(request.workspace(), id)
                ? staged.apply(request.actor(), request.workspace(), id)
                : service.apply(request.actor(), request.workspace(), id);
    }

    @Post
    @Mapping("/runs/{id}/cancel")
    public SyncRepository.Run cancel(String id) {
        var result = service.cancel(request.actor(), request.workspace(), id);
        staged.discard(request.workspace(), id);
        return result;
    }

    @Get
    @Mapping("/observations/{id}")
    public SyncRepository.Observation observation(String id) {
        governance.require(
                request.actor(),
                request.workspace(),
                id,
                io.catalogx.core.governance.GovernanceRepository.Action.VIEW);
        return service.observation(request.actor(), request.workspace(), id);
    }

    @Get
    @Mapping("/tasks/{id}/scan-settings")
    public io.catalogx.core.sync.StagedSyncRepository.Settings settings(String id) {
        return staged.settings(request.actor(), request.workspace(), id);
    }

    @Put
    @Mapping("/tasks/{id}/scan-settings")
    public io.catalogx.core.sync.StagedSyncRepository.Settings settings(
            Context context, String id) {
        var input = RequestBody.read(context, SettingsInput.class);
        return staged.settings(
                request.actor(),
                request.workspace(),
                id,
                input.connectionId(),
                input.maxObjects(),
                input.timeoutSeconds(),
                input.version());
    }

    @Get
    @Mapping("/runs/{id}/progress")
    public io.catalogx.core.sync.StagedSyncRepository.Progress progress(String id) {
        return staged.progress(request.actor(), request.workspace(), id);
    }

    @Post
    @Mapping("/runs/{id}/resume")
    public io.catalogx.core.sync.SyncRepository.Run resume(String id) {
        return staged.resume(request.actor(), request.workspace(), id);
    }

    public record SettingsInput(
            String connectionId, Integer maxObjects, Integer timeoutSeconds, Long version) {}

    public record Input(
            String name,
            String metalake,
            String catalog,
            String schema,
            List<String> kinds,
            Integer intervalSeconds,
            Boolean enabled,
            Long version) {}
}

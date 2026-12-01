package io.catalogx.core.sync;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;

import java.util.*;

public final class SyncService {
    private final SyncRepository repository;
    private final AccessService access;

    public SyncService(SyncRepository repository, AccessService access) {
        this.repository = repository;
        this.access = access;
    }

    public void authorize(Actor actor, String workspace) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
    }

    public PageSlice<SyncRepository.Task> tasks(Actor actor, String workspace, int page, int size) {
        authorize(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.tasks(workspace, page, size);
    }

    public SyncRepository.Task task(Actor actor, String workspace, String id) {
        authorize(actor, workspace);
        return repository.task(workspace, Checks.id(id)).orElseThrow(DomainException::missing);
    }

    public SyncRepository.Task save(
            Actor actor,
            String workspace,
            String id,
            Long version,
            String name,
            String metalake,
            String catalog,
            String schema,
            List<String> kinds,
            int interval,
            boolean enabled) {
        authorize(actor, workspace);
        if (kinds == null
                || kinds.isEmpty()
                || kinds.size() > 5
                || new HashSet<>(kinds).size() != kinds.size()
                || kinds.stream()
                        .anyMatch(
                                k ->
                                        k == null
                                                || !Set.of(
                                                                "TABLE",
                                                                "FILESET",
                                                                "TOPIC",
                                                                "MODEL",
                                                                "FUNCTION")
                                                        .contains(k)))
            throw DomainException.invalid("请选择不重复的有效资产类型");
        if (interval != 0 && (interval < 300 || interval > 86400))
            throw DomainException.invalid("定时扫描周期须为 300–86400 秒，0 表示仅手动");
        if (id != null && (version == null || version < 0))
            throw DomainException.invalid("请提供任务版本号");
        return repository.save(
                workspace,
                actor,
                id == null ? null : Checks.id(id),
                version,
                Checks.text(name, "任务名称", 120),
                identifier(metalake),
                identifier(catalog),
                identifier(schema),
                kinds.stream().sorted().toList(),
                interval,
                enabled);
    }

    private static String identifier(String value) {
        String name = Checks.text(value, "目录标识", 128);
        if (name.equals(".")
                || name.equals("..")
                || name.chars()
                        .anyMatch(
                                c ->
                                        c == '/'
                                                || c == '\\'
                                                || c == '%'
                                                || Character.isISOControl(c)))
            throw DomainException.invalid("目录标识无效");
        return name;
    }

    public void delete(Actor actor, String workspace, String id, Long version) {
        authorize(actor, workspace);
        if (version == null || version < 0) throw DomainException.invalid("请提供任务版本号");
        repository.delete(workspace, actor, Checks.id(id), version);
    }

    public SyncRepository.Run run(Actor actor, String workspace, String id) {
        authorize(actor, workspace);
        return repository.run(workspace, Checks.id(id)).orElseThrow(DomainException::missing);
    }

    public PageSlice<SyncRepository.Run> runs(
            Actor actor, String workspace, String taskId, int page, int size) {
        authorize(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.runs(
                workspace, taskId == null || taskId.isBlank() ? "" : Checks.id(taskId), page, size);
    }

    public PageSlice<SyncRepository.Change> changes(
            Actor actor, String workspace, String id, int page, int size) {
        return changes(actor, workspace, id, page, size, "");
    }

    public PageSlice<SyncRepository.Change> changes(
            Actor actor, String workspace, String id, int page, int size, String action) {
        run(actor, workspace, id);
        AssetService.requirePage(page, size);
        String filter = action == null ? "" : action;
        if (!Set.of("", "NEW", "UPDATED", "UNCHANGED", "MISSING", "CONFLICT").contains(filter))
            throw DomainException.invalid("差异类型无效");
        return repository.changes(workspace, id, page, size, filter);
    }

    public SyncRepository.Run apply(Actor actor, String workspace, String id) {
        run(actor, workspace, id);
        return repository.apply(workspace, id, actor);
    }

    public SyncRepository.Run cancel(Actor actor, String workspace, String id) {
        run(actor, workspace, id);
        repository.finish(workspace, id, actor, "CANCELLED", "已取消扫描或丢弃差异");
        return run(actor, workspace, id);
    }

    public SyncRepository.Observation observation(Actor actor, String workspace, String id) {
        access.requireMember(actor, workspace);
        return repository
                .observation(workspace, Checks.id(id))
                .orElseThrow(DomainException::missing);
    }
}

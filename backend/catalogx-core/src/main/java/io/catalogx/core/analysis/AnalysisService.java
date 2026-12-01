package io.catalogx.core.analysis;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;

public final class AnalysisService {
    private final AnalysisRepository repository;
    private final AccessService access;

    public java.util.List<AnalysisRepository.Binding> bindings(Actor actor, String workspace) {
        authorize(actor, workspace);
        return repository.bindings(workspace);
    }

    public AnalysisRepository.Binding bind(
            Actor actor,
            String workspace,
            String id,
            Long version,
            String metalake,
            String catalog,
            String alias) {
        authorize(actor, workspace);
        return repository.saveBinding(
                workspace,
                actor,
                id == null ? null : Checks.id(id),
                version,
                Checks.text(metalake, "Metalake", 128),
                Checks.text(catalog, "目录", 128),
                Checks.text(alias, "查询目录别名", 128));
    }

    public void unbind(Actor actor, String workspace, String id, Long version) {
        authorize(actor, workspace);
        if (version == null || version < 0) throw DomainException.invalid("必须提供映射版本号");
        repository.deleteBinding(workspace, actor, Checks.id(id), version);
    }

    public record Preview(String sql, String source) {}

    public Preview preview(
            Actor actor, String workspace, String assetId, int rows, CatalogRepository assets) {
        authorize(actor, workspace);
        if (rows < 1 || rows > 1000) throw DomainException.invalid("预览行数须为 1–1000");
        var asset =
                assets.asset(workspace, Checks.id(assetId)).orElseThrow(DomainException::missing);
        if (!asset.kind().equals("TABLE") || !asset.source().startsWith("gravitino://"))
            throw DomainException.invalid("此资产尚无可用表来源");
        String[] parts = asset.source().substring("gravitino://".length()).split("/", -1);
        if (parts.length != 4) throw DomainException.invalid("表来源引用格式不兼容");
        try {
            for (int i = 0; i < parts.length; i++)
                parts[i] =
                        java.net.URLDecoder.decode(
                                parts[i], java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException error) {
            throw DomainException.invalid("表来源引用编码无效");
        }
        String metalake = parts[0], catalog = parts[1];
        var binding =
                repository.bindings(workspace).stream()
                        .filter(b -> b.metalake().equals(metalake) && b.catalog().equals(catalog))
                        .findFirst()
                        .orElseThrow(
                                () ->
                                        new DomainException(
                                                409,
                                                "CATALOG_MAPPING_REQUIRED",
                                                "请先配置外部目录到 SwanLake 查询别名的映射"));
        return new Preview(
                "SELECT * FROM "
                        + quote(binding.queryCatalog())
                        + "."
                        + quote(parts[2])
                        + "."
                        + quote(parts[3])
                        + " LIMIT "
                        + rows,
                asset.source());
    }

    private static String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    public AnalysisService(AnalysisRepository repository, AccessService access) {
        this.repository = repository;
        this.access = access;
    }

    public void authorize(Actor actor, String workspace) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
    }

    public PageSlice<AnalysisRepository.Run> history(
            Actor actor, String workspace, String search, String state, int page, int size) {
        authorize(actor, workspace);
        AssetService.requirePage(page, size);
        String filter = Checks.optionalText(state, 24);
        if (!filter.isBlank()
                && !java.util.Set.of("RUNNING", "SUCCEEDED", "FAILED", "CANCELLED", "INTERRUPTED")
                        .contains(filter)) throw DomainException.invalid("无效查询状态");
        return repository.runs(
                workspace, actor.id(), Checks.optionalText(search, 120), filter, page, size);
    }

    public PageSlice<AnalysisRepository.Saved> saved(
            Actor actor, String workspace, String search, int page, int size) {
        authorize(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.saved(
                workspace, actor.id(), Checks.optionalText(search, 120), page, size);
    }

    public AnalysisRepository.Saved save(
            Actor actor,
            String workspace,
            String id,
            Long version,
            String name,
            String sql,
            int maxRows) {
        authorize(actor, workspace);
        if (maxRows < 1 || maxRows > 1000) throw DomainException.invalid("结果上限须为 1–1000 行");
        return repository.save(
                workspace,
                actor,
                id == null ? null : Checks.id(id),
                version,
                Checks.text(name, "分析名称", 120),
                Checks.text(sql, "SQL", 10000),
                maxRows);
    }

    public void delete(Actor actor, String workspace, String id, Long version) {
        authorize(actor, workspace);
        if (version == null || version < 0) throw DomainException.invalid("必须提供分析版本号");
        repository.deleteSaved(workspace, actor, Checks.id(id), version);
    }
}

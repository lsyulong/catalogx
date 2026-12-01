package io.catalogx.core.assets;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.identity.Actor;

import java.util.Set;

public final class AssetService {
    private final CatalogRepository repository;
    private final AccessService access;
    private final io.catalogx.core.governance.GovernanceService governance;

    public AssetService(CatalogRepository repository, AccessService access) {
        this(repository, access, null);
    }

    public AssetService(
            CatalogRepository repository,
            AccessService access,
            io.catalogx.core.governance.GovernanceService governance) {
        this.repository = repository;
        this.access = access;
        this.governance = governance;
    }

    public PageSlice<Asset> list(Actor actor, String workspace, String search, int page, int size) {
        access.requireMember(actor, workspace);
        requirePage(page, size);
        return governance == null
                ? repository.assets(workspace, Checks.optionalText(search, 120), page, size)
                : governance.search(actor, workspace, search, page, size);
    }

    public Asset create(
            Actor actor,
            String workspace,
            String name,
            String qualifiedName,
            String kind,
            String description) {
        access.requireWrite(actor, workspace);
        if (!Set.of("TABLE", "VIEW", "FILESET", "TOPIC", "MODEL", "FUNCTION")
                .contains(kind == null ? "" : kind)) throw DomainException.invalid("无效的资产类型");
        return repository.createAsset(
                workspace,
                Checks.text(name, "资产名称", 120),
                Checks.text(qualifiedName, "完整名称", 255),
                kind,
                Checks.optionalText(description, 2000),
                actor);
    }

    public Asset update(
            Actor actor,
            String workspace,
            String id,
            long version,
            String name,
            String description) {
        access.requireWrite(actor, workspace);
        if (version < 0) throw DomainException.invalid("缺少有效版本号");
        if (governance != null)
            governance.require(
                    actor,
                    workspace,
                    id,
                    io.catalogx.core.governance.GovernanceRepository.Action.MANAGE);
        return repository.updateAsset(
                workspace,
                Checks.id(id),
                version,
                Checks.text(name, "资产名称", 120),
                Checks.optionalText(description, 2000),
                actor);
    }

    public void delete(Actor actor, String workspace, String id, long version) {
        access.requireWrite(actor, workspace);
        if (version < 0) throw DomainException.invalid("缺少有效版本号");
        if (governance != null)
            governance.require(
                    actor,
                    workspace,
                    id,
                    io.catalogx.core.governance.GovernanceRepository.Action.MANAGE);
        repository.deleteAsset(workspace, Checks.id(id), version, actor);
    }

    public static void requirePage(int page, int size) {
        if (page < 1 || page > 100000 || size < 1 || size > 100)
            throw DomainException.invalid("分页范围无效，单页最多 100 条");
    }
}

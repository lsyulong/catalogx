package io.catalogx.core.workspace;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.AssetService;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.audit.AuditEvent;
import io.catalogx.core.identity.Actor;

import java.util.List;

public final class WorkspaceService {
    private final CatalogRepository repository;
    private final AccessService access;
    private final WorkspaceSessions sessions;

    public WorkspaceService(CatalogRepository repository, AccessService access) {
        this(repository, access, WorkspaceSessions.NONE);
    }

    public WorkspaceService(
            CatalogRepository repository, AccessService access, WorkspaceSessions sessions) {
        this.sessions = sessions;
        this.repository = repository;
        this.access = access;
    }

    public List<Workspace> list(Actor actor) {
        return repository.workspaces(actor.id());
    }

    public Workspace create(Actor actor, String slug, String name) {
        access.requireAdministrator(actor);
        if (slug == null || !slug.matches("[a-z][a-z0-9-]{1,47}"))
            throw DomainException.invalid("工作空间标识需为 2–48 位小写字母、数字或连字符");
        return repository.createWorkspace(slug, Checks.text(name, "工作空间名称", 100), actor);
    }

    public List<CatalogRepository.Member> members(Actor actor, String workspace) {
        access.requireOwner(actor, workspace);
        return repository.members(workspace);
    }

    public void setMember(Actor actor, String workspace, String userId, Workspace.Role role) {
        access.requireOwner(actor, workspace);
        if (role == null || role == Workspace.Role.OWNER)
            throw DomainException.invalid("成员角色可选 EDITOR 或 VIEWER");
        if (repository.role(workspace, Checks.id(userId)).orElse(null) == Workspace.Role.OWNER)
            throw DomainException.invalid("此入口不能更改工作空间所有者");
        repository.userById(userId).filter(u -> u.enabled()).orElseThrow(DomainException::missing);
        repository.setMembership(workspace, userId, role, actor);
        sessions.revoke(workspace, userId);
    }

    public void removeMember(Actor actor, String workspace, String userId) {
        access.requireOwner(actor, workspace);
        if (repository.role(workspace, Checks.id(userId)).orElse(null) == Workspace.Role.OWNER)
            throw DomainException.invalid("不能移除工作空间所有者");
        repository.removeMembership(workspace, userId, actor);
        sessions.revoke(workspace, userId);
    }

    public CatalogRepository.Ownership ownership(Actor actor, String workspace) {
        access.requireOwner(actor, workspace);
        return repository.ownership(workspace);
    }

    public CatalogRepository.Ownership transfer(
            Actor actor, String workspace, String targetId, Long version) {
        access.requireOwner(actor, workspace);
        if (version == null || version < 0) throw DomainException.invalid("请提供所有权版本号");
        var result = repository.transferOwnership(workspace, Checks.id(targetId), version, actor);
        sessions.revoke(workspace, actor.id());
        sessions.revoke(workspace, targetId);
        return result;
    }

    public PageSlice<AuditEvent> audit(Actor actor, String workspace, int page, int size) {
        if (!access.requireMember(actor, workspace).canWrite()) throw DomainException.denied();
        AssetService.requirePage(page, size);
        return repository.audit(workspace, page, size);
    }
}

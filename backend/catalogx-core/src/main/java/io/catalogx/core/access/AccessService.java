package io.catalogx.core.access;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.workspace.Workspace;

import java.util.List;

/** Every workspace action rechecks membership. Tokens never cache workspace authority. */
public final class AccessService {
    private final CatalogRepository repository;

    public AccessService(CatalogRepository repository) {
        this.repository = repository;
    }

    public Workspace.Role requireMember(Actor actor, String workspaceId) {
        Checks.id(workspaceId);
        return repository.role(workspaceId, actor.id()).orElseThrow(DomainException::denied);
    }

    public void requireWrite(Actor actor, String workspaceId) {
        if (!requireMember(actor, workspaceId).canWrite()) throw DomainException.denied();
    }

    public void requireOwner(Actor actor, String workspaceId) {
        if (requireMember(actor, workspaceId) != Workspace.Role.OWNER)
            throw DomainException.denied();
    }

    public void requireAdministrator(Actor actor) {
        if (!actor.administrator()) throw DomainException.denied();
    }

    public List<String> permissions(String userId, String workspaceId) {
        if (workspaceId == null || workspaceId.isBlank()) return List.of();
        var role = repository.role(workspaceId, userId);
        if (role.isEmpty()) return List.of();
        return role.get().canWrite()
                ? List.of("asset:read", "asset:write", "audit:read")
                : List.of("asset:read");
    }
}

package io.catalogx.core;

import io.catalogx.core.assets.Asset;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.audit.AuditEvent;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.identity.UserAccount;
import io.catalogx.core.workspace.Workspace;

import java.util.List;
import java.util.Optional;

/** Platform persistence port. Mutations and their audit records must commit atomically. */
public interface CatalogRepository {
    UserAccount manageUser(
            String id,
            long version,
            String displayName,
            boolean enabled,
            boolean administrator,
            Actor actor);

    UserAccount renameUser(String id, long version, String displayName, Actor actor);

    UserAccount changePassword(
            String id,
            long version,
            String passwordHash,
            boolean mustChange,
            boolean administrative,
            Actor actor);

    UserAccount revokeSessions(String id, long version, Actor actor);

    PageSlice<AuditEvent> platformAudit(int page, int size);

    record Ownership(String ownerId, long version) {}

    Ownership ownership(String workspace);

    Ownership transferOwnership(String workspace, String targetId, long version, Actor actor);

    void recordEvent(String workspace, Actor actor, String action, String target, String summary);

    Asset importExternal(
            String workspace,
            String name,
            String qualifiedName,
            String description,
            String source,
            Actor actor);

    Asset importTypedExternal(
            String workspace,
            String name,
            String qualifiedName,
            String kind,
            String description,
            String source,
            Actor actor);

    Optional<UserAccount> userByUsername(String username);

    Optional<UserAccount> userById(String id);

    PageSlice<UserAccount> users(String search, int page, int size);

    long userCount();

    void bootstrap(UserAccount owner, Workspace workspace);

    void createUser(UserAccount user, Actor actor);

    List<Workspace> workspaces(String userId);

    Optional<Workspace.Role> role(String workspaceId, String userId);

    Workspace createWorkspace(String slug, String name, Actor actor);

    void setMembership(String workspaceId, String userId, Workspace.Role role, Actor actor);

    void removeMembership(String workspaceId, String userId, Actor actor);

    List<Member> members(String workspaceId);

    PageSlice<Asset> assets(String workspaceId, String search, int page, int size);

    Optional<Asset> asset(String workspaceId, String id);

    Optional<Asset> assetByQualifiedName(String workspaceId, String qualifiedName);

    Asset createAsset(
            String workspaceId,
            String name,
            String qualifiedName,
            String kind,
            String description,
            Actor actor);

    Asset updateAsset(
            String workspaceId,
            String id,
            long version,
            String name,
            String description,
            Actor actor);

    void deleteAsset(String workspaceId, String id, long version, Actor actor);

    PageSlice<AuditEvent> audit(String workspaceId, int page, int size);

    record Member(String userId, String username, String displayName, Workspace.Role role) {}
}

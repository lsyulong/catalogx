package io.catalogx.core.workspace;

/** Notification after a durable membership change. Data fences remain authoritative. */
@FunctionalInterface
public interface WorkspaceSessions {
    void revoke(String workspace, String userId);

    WorkspaceSessions NONE = (workspace, userId) -> {};
}

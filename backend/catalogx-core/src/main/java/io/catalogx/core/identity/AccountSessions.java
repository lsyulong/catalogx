package io.catalogx.core.identity;

/**
 * Best-effort runtime cleanup after durable credential revision commit. Revisions enforce access.
 */
public interface AccountSessions {
    void revoked(String userId, long newAuthVersion);
}

package io.catalogx.core.identity;

import io.catalogx.core.assets.PageSlice;

import java.time.OffsetDateTime;
import java.util.*;

public interface EnterpriseIdentityRepository {
    record State(
            String id,
            String browserHash,
            String nonce,
            String encryptedVerifier,
            OffsetDateTime createdAt,
            OffsetDateTime expiresAt) {
        @Override
        public String toString() {
            return "OidcState[REDACTED]";
        }
    }

    record Ticket(
            String id,
            String browserHash,
            String userId,
            long authVersion,
            OffsetDateTime expiresAt) {
        @Override
        public String toString() {
            return "OidcTicket[REDACTED]";
        }
    }

    record Identity(
            String id,
            String issuer,
            String subject,
            String userId,
            boolean enabled,
            long version) {}

    void state(State state);

    State consumeState(String hash, String browserHash);

    void ticket(Ticket ticket);

    Ticket consumeTicket(String hash, String browserHash);

    UserAccount resolve(
            String issuer,
            String subject,
            String name,
            Map<String, String> roles,
            String sid,
            boolean autoProvision);

    PageSlice<Identity> identities(int page, int size);

    Identity link(Actor actor, String issuer, String subject, String userId, long userVersion);

    Identity status(Actor actor, String id, long version, boolean enabled);

    List<UserAccount> logout(String issuer, String subject, String sid, String replayId);

    boolean throttle(String hash, long window, int limit);
}

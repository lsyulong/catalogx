package io.catalogx.core.execution;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;

import java.time.OffsetDateTime;
import java.util.Optional;

public interface ExecutionRepository {
    record Profile(
            String id,
            String workspaceId,
            String name,
            String catalogConnectionId,
            String queryConnectionId,
            String metalake,
            String catalog,
            String queryCatalog,
            String plan,
            String state,
            String message,
            long version,
            long catalogRevision,
            long queryRevision,
            boolean memberSqlEnabled,
            String sourceProvider,
            String sourceSchema) {
        public Profile(
                String id,
                String workspaceId,
                String name,
                String catalogConnectionId,
                String queryConnectionId,
                String metalake,
                String catalog,
                String queryCatalog,
                String plan,
                String state,
                String message,
                long version,
                long catalogRevision,
                long queryRevision,
                boolean memberSqlEnabled) {
            this(
                    id,
                    workspaceId,
                    name,
                    catalogConnectionId,
                    queryConnectionId,
                    metalake,
                    catalog,
                    queryCatalog,
                    plan,
                    state,
                    message,
                    version,
                    catalogRevision,
                    queryRevision,
                    memberSqlEnabled,
                    "jdbc-postgresql",
                    "");
        }
    }

    record ProfileRevision(String id, long version) {}

    record Run(
            String id,
            String workspaceId,
            String actorId,
            String profileId,
            long profileVersion,
            long authVersion,
            String sql,
            String mode,
            String state,
            String message,
            OffsetDateTime createdAt,
            String finishedAt,
            String expiresAt,
            long rowCount,
            long byteCount,
            long maxRows,
            boolean truncated,
            String sha256,
            long version,
            boolean resultAvailable,
            java.util.List<ProfileRevision> additionalProfiles) {
        public Run {
            additionalProfiles = java.util.List.copyOf(additionalProfiles);
        }

        @Override
        public String toString() {
            return "ManagedRun[id=" + id + ", state=" + state + ", payload=REDACTED]";
        }
    }

    PageSlice<Profile> profiles(String workspace, int page, int size);

    Optional<Profile> profile(String workspace, String id);

    Profile createProfile(Profile profile, Actor actor);

    Profile transitionProfile(
            String workspace,
            String id,
            Actor actor,
            long version,
            String from,
            String to,
            String message);

    void begin(Run run, Actor actor, int capacity);

    record SemanticSource(
            String model,
            String metric,
            String source,
            String assetId,
            String fingerprint,
            String definitionHash,
            String expression,
            String scope,
            String subset) {}

    default void begin(Run run, Actor actor, int capacity, SemanticSource evidence) {
        if (evidence != null)
            throw new UnsupportedOperationException("Semantic provenance unavailable");
        begin(run, actor, capacity);
    }

    default Optional<SemanticSource> semanticSource(String workspace, String id, String actor) {
        return Optional.empty();
    }

    boolean start(String workspace, String id, Actor actor);

    boolean canContinue(Run run);

    String resultManifestSha256(String workspace, String id);

    Optional<Run> run(String workspace, String id, String actor);

    PageSlice<Run> runs(String workspace, String actor, int page, int size);

    default PageSlice<Run> runs(
            String workspace,
            String actor,
            int page,
            int size,
            String state,
            OffsetDateTime since) {
        if (state != null || since != null)
            throw new UnsupportedOperationException("History filtering unavailable");
        return runs(workspace, actor, page, size);
    }

    default boolean finish(
            String workspace,
            String id,
            Actor actor,
            String state,
            String message,
            long rows,
            long bytes,
            boolean truncated,
            String sha256,
            OffsetDateTime expiry) {
        return finish(
                workspace, id, actor, state, message, rows, bytes, truncated, sha256, "", expiry);
    }

    boolean finish(
            String workspace,
            String id,
            Actor actor,
            String state,
            String message,
            long rows,
            long bytes,
            boolean truncated,
            String sha256,
            String integrityManifestSha256,
            OffsetDateTime expiry);

    boolean cancel(String workspace, String id, Actor actor);

    void recover();

    java.util.List<Run> expired(int limit);

    void expire(String workspace, String id);
}

package io.catalogx.core.analysis;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;

import java.time.Instant;
import java.util.Optional;

/**
 * Durable analysis and upstream-operation metadata. State transitions include audit in one
 * transaction.
 */
public interface AnalysisRepository {
    record Run(
            String id,
            String workspaceId,
            String actorId,
            String sql,
            int maxRows,
            String state,
            Instant startedAt,
            Instant finishedAt,
            int rowCount,
            boolean truncated,
            String message) {
        @Override
        public String toString() {
            return "Run[id=" + id + ", state=" + state + ", sql=REDACTED]";
        }
    }

    record Saved(
            String id,
            String workspaceId,
            String actorId,
            String name,
            String sql,
            int maxRows,
            long version,
            Instant updatedAt) {
        @Override
        public String toString() {
            return "Saved[id=" + id + ", sql=REDACTED]";
        }
    }

    record Operation(
            String id,
            String workspaceId,
            String actorId,
            String operationId,
            String state,
            Instant startedAt,
            Instant finishedAt,
            String message) {}

    record Binding(
            String id,
            String workspaceId,
            String metalake,
            String catalog,
            String queryCatalog,
            long version) {}

    java.util.List<Binding> bindings(String workspace);

    Binding saveBinding(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String metalake,
            String catalog,
            String queryCatalog);

    void deleteBinding(String workspace, Actor actor, String id, long version);

    void resolveOperation(String workspace, Actor actor, String id, String state, String message);

    void beginRun(Run run, Actor actor);

    boolean finishRun(
            String workspace,
            String id,
            Actor actor,
            String state,
            int rowCount,
            boolean truncated,
            String message,
            Instant finishedAt);

    Optional<Run> run(String workspace, String id, String actorId);

    PageSlice<Run> runs(
            String workspace, String actorId, String search, String state, int page, int size);

    PageSlice<Saved> saved(String workspace, String actorId, String search, int page, int size);

    Saved save(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String name,
            String sql,
            int maxRows);

    void deleteSaved(String workspace, Actor actor, String id, long version);

    Operation beginOperation(String workspace, Actor actor, String operationId);

    void finishOperation(String workspace, Actor actor, String id, String state, String message);

    PageSlice<Operation> operations(String workspace, int page, int size);
}

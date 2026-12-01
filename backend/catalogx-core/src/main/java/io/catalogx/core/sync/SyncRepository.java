package io.catalogx.core.sync;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;

import java.time.Instant;
import java.util.*;

/** Durable scan plans; applying a plan, observations and audit is one local transaction. */
public interface SyncRepository {
    record Task(
            String id,
            String workspaceId,
            String name,
            String metalake,
            String catalog,
            String schema,
            List<String> kinds,
            int intervalSeconds,
            boolean enabled,
            String ownerId,
            long version,
            Instant nextScanAt) {}

    record Run(
            String id,
            String workspaceId,
            String taskId,
            String actorId,
            String state,
            Instant startedAt,
            Instant finishedAt,
            Instant leaseUntil,
            int total,
            int newCount,
            int updatedCount,
            int missingCount,
            int conflictCount,
            String message) {}

    record External(
            String source, String qualifiedName, String name, String kind, String description) {}

    record Change(
            String id,
            String runId,
            String source,
            String qualifiedName,
            String name,
            String kind,
            String description,
            String action,
            String assetId,
            Long assetVersion,
            Long observationVersion,
            String reason) {}

    record Observation(
            String assetId,
            String source,
            String name,
            String kind,
            String description,
            String state,
            long version,
            Instant observedAt) {}

    PageSlice<Task> tasks(String workspace, int page, int size);

    Optional<Task> task(String workspace, String id);

    Task save(
            String workspace,
            Actor actor,
            String id,
            Long version,
            String name,
            String metalake,
            String catalog,
            String schema,
            List<String> kinds,
            int interval,
            boolean enabled);

    void delete(String workspace, Actor actor, String id, long version);

    List<Task> due(Instant now);

    void pause(Task task, Actor actor);

    Run begin(Task task, Actor actor);

    Optional<Run> run(String workspace, String id);

    PageSlice<Run> runs(String workspace, String taskId, int page, int size);

    boolean active(String workspace, String id);

    void complete(Task task, Run run, Actor actor, List<External> snapshot);

    void finish(String workspace, String id, Actor actor, String state, String message);

    void expire(Instant now);

    PageSlice<Change> changes(String workspace, String runId, int page, int size);

    default PageSlice<Change> changes(
            String workspace, String runId, int page, int size, String action) {
        return changes(workspace, runId, page, size);
    }

    Run apply(String workspace, String id, Actor actor);

    Optional<Observation> observation(String workspace, String assetId);
}

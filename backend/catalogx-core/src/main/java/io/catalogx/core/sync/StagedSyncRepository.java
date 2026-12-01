package io.catalogx.core.sync;

import io.catalogx.core.identity.Actor;

import java.util.*;

public interface StagedSyncRepository {
    record Settings(
            String taskId, String connectionId, int maxObjects, int timeoutSeconds, long version) {}

    record Checkpoint(
            String runId,
            String workspaceId,
            String taskId,
            String connectionId,
            long taskVersion,
            long settingsVersion,
            long connectionVersion,
            int maxObjects,
            int timeoutSeconds,
            String executor,
            String phase) {}

    record Progress(
            String runId, String phase, long discovered, long processed, String leaseUntil) {}

    record Identifier(String kind, String name) {}

    record Detail(Identifier identifier, SyncRepository.External value) {}

    Optional<Settings> settings(String workspace, String task);

    Settings settings(
            String workspace,
            Actor actor,
            String task,
            String connection,
            int maxObjects,
            int seconds,
            long version);

    Optional<Checkpoint> checkpoint(String workspace, String run);

    Checkpoint claim(
            SyncRepository.Task task,
            SyncRepository.Run run,
            Actor actor,
            Settings settings,
            long connectionVersion,
            boolean resume);

    void inventory(Checkpoint checkpoint, List<Identifier> names);

    void inventoried(Checkpoint checkpoint);

    List<Identifier> pending(Checkpoint checkpoint, int limit);

    default void object(Checkpoint checkpoint, Identifier name, SyncRepository.External object) {
        details(checkpoint, List.of(new Detail(name, object)));
    }

    void details(Checkpoint checkpoint, List<Detail> batch);

    void verifyStart(Checkpoint checkpoint);

    void verify(Checkpoint checkpoint, List<Identifier> names);

    void complete(Checkpoint checkpoint, Actor actor);

    void heartbeat(Checkpoint checkpoint);

    Progress progress(String workspace, String run);

    SyncRepository.Run apply(String workspace, String run, Actor actor);

    void discard(String workspace, String run);
}

package io.catalogx.core.governance;

import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;

import java.time.OffsetDateTime;
import java.util.*;

public interface GovernanceRepository {
    enum Action {
        VIEW,
        MANAGE,
        QUERY,
        EXPORT
    }

    record Profile(
            String assetId,
            String workspaceId,
            List<String> tags,
            String ownerId,
            boolean restricted,
            String status,
            Map<String, Object> metadata,
            String observedAt,
            long version) {}

    record Grant(
            String id,
            String workspaceId,
            String assetId,
            String userId,
            Action action,
            OffsetDateTime expiresAt,
            boolean revoked,
            long version) {}

    record Request(
            String id,
            String workspaceId,
            String assetId,
            String userId,
            Action action,
            String reason,
            String state,
            String decision,
            String expiresAt,
            OffsetDateTime createdAt,
            long version) {}

    record ColumnLink(String sourceColumn, String targetColumn) {}

    record DatasetRef(String namespace, String name) {}

    record ColumnDependency(
            DatasetRef input, DatasetRef output, String sourceColumn, String targetColumn) {}

    record LineageDatasets(
            List<DatasetRef> inputs, List<DatasetRef> outputs, List<ColumnDependency> columns) {
        public LineageDatasets {
            inputs = List.copyOf(inputs);
            outputs = List.copyOf(outputs);
            columns = columns == null ? List.of() : List.copyOf(columns);
        }
    }

    record LineageRun(String id, String namespace, String job, OffsetDateTime observedAt) {}

    record Edge(
            String id,
            String workspaceId,
            String eventId,
            String sourceId,
            String targetId,
            String source,
            OffsetDateTime observedAt,
            List<ColumnLink> columns) {
        public Edge {
            columns = List.copyOf(columns);
        }

        public Edge(
                String id,
                String workspaceId,
                String eventId,
                String sourceId,
                String targetId,
                String source,
                OffsetDateTime observedAt) {
            this(id, workspaceId, eventId, sourceId, targetId, source, observedAt, List.of());
        }
    }

    boolean permitted(String workspace, String asset, String user, Action action);

    PageSlice<Asset> search(
            String workspace, String user, boolean owner, String search, int page, int size);

    List<Asset> lookup(String workspace, String user, boolean owner, List<String> ids);

    Profile profile(String workspace, String asset);

    Profile saveProfile(
            String workspace,
            Actor actor,
            String asset,
            long version,
            List<String> tags,
            String owner,
            boolean restricted,
            String status);

    Profile observe(
            String workspace,
            Actor actor,
            String asset,
            Map<String, Object> document,
            String searchText);

    Request request(String workspace, Actor actor, String asset, Action action, String reason);

    PageSlice<Request> requests(String workspace, String user, boolean owner, int page, int size);

    Request decide(
            String workspace,
            Actor actor,
            String id,
            long version,
            boolean approve,
            String decision,
            OffsetDateTime expiry);

    PageSlice<Grant> grants(String workspace, String user, boolean owner, int page, int size);

    Grant revoke(String workspace, Actor actor, String id, long version);

    Edge ingest(
            String workspace,
            Actor actor,
            String event,
            String from,
            String to,
            String source,
            OffsetDateTime observed);

    record LineageEvent(
            String eventId,
            String sourceId,
            String targetId,
            String source,
            OffsetDateTime observedAt,
            List<ColumnLink> columns) {
        public LineageEvent {
            columns = List.copyOf(columns);
        }
    }

    List<Edge> ingestEvent(String workspace, Actor actor, List<LineageEvent> events);

    void rememberLineageStart(
            String workspace, Actor actor, LineageRun run, LineageDatasets datasets);

    Optional<LineageDatasets> lineageStart(String workspace, LineageRun run);

    PageSlice<Edge> lineage(
            String workspace, String asset, String user, boolean owner, int page, int size);
}

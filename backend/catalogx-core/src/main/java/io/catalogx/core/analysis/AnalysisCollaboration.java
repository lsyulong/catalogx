package io.catalogx.core.analysis;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;

import java.time.OffsetDateTime;
import java.util.List;

public interface AnalysisCollaboration {
    record Document(
            String id,
            String workspaceId,
            String actorId,
            String name,
            String sql,
            int maxRows,
            long version,
            OffsetDateTime updatedAt,
            String folder,
            List<String> tags,
            boolean shared) {
        @Override
        public String toString() {
            return "AnalysisDocument[id=" + id + ", payload=REDACTED]";
        }
    }

    PageSlice<Document> list(String workspace, String user, String search, int page, int size);

    Document read(String workspace, String user, String id);

    PageSlice<Document> versions(String workspace, String user, String id, int page, int size);

    Document sharing(
            String workspace,
            Actor actor,
            String id,
            long version,
            String folder,
            List<String> tags,
            boolean shared);

    Document copy(String workspace, Actor actor, String id);
}

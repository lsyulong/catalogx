package io.catalogx.core.execution;

import io.catalogx.spi.QueryProvider;

import java.io.InputStream;
import java.time.Instant;

public interface ResultStore {
    record StorageStatus(boolean available, long usedBytes, long freeBytes, long artifacts) {}

    default StorageStatus status() {
        return new StorageStatus(false, 0, 0, 0);
    }

    record Artifact(long bytes, String sha256, String integrityManifestSha256) {}

    interface Writer extends QueryProvider.BatchConsumer, AutoCloseable {
        Artifact commit();

        @Override
        void close();
    }

    Writer create(String workspace, String id, boolean csv, long maxBytes);

    QueryProvider.QueryResult page(
            String workspace, String id, int page, int size, boolean truncated, Artifact artifact);

    InputStream open(String workspace, String id, boolean csv, long bytes, String sha256);

    default InputStream openCsv(String workspace, String id, Artifact artifact) {
        return open(workspace, id, true, artifact.bytes(), artifact.sha256());
    }

    void delete(String workspace, String id);

    void sweep(Instant before);
}

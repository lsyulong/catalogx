package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.DomainException;
import io.catalogx.infrastructure.results.LocalResultStore;
import io.catalogx.spi.QueryProvider;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

class LocalResultStoreTest {
    @TempDir Path directory;

    @Test
    void streamsCsvWithFormulaProtectionAndIntegrityChecks() throws Exception {
        var store = new LocalResultStore(directory);
        String workspace = UUID.randomUUID().toString(), id = UUID.randomUUID().toString();
        io.catalogx.core.execution.ResultStore.Artifact artifact;
        try (var writer = store.create(workspace, id, true, 1024 * 1024)) {
            writer.columns(List.of(new QueryProvider.Column("=column", "text")));
            for (int i = 0; i < 100; i++) writer.rows(List.of(List.of("=1+1")));
            artifact = writer.commit();
        }
        try (var input = store.openCsv(workspace, id, artifact)) {
            String csv = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(csv.contains("\"'=column\""));
            assertTrue(csv.contains("\"'=1+1\""));
        }
        Files.writeString(directory.resolve(workspace).resolve(id + ".csv"), "changed");
        assertThrows(
                DomainException.class,
                () -> store.open(workspace, id, true, artifact.bytes(), artifact.sha256()));
        store.delete(workspace, id);
        assertFalse(Files.exists(directory.resolve(workspace).resolve(id + ".csv")));
    }

    @Test
    void previewPagesSurviveNewStoreInstanceAndPreserveNulls() throws Exception {
        String workspace = UUID.randomUUID().toString(), id = UUID.randomUUID().toString();
        var store = new LocalResultStore(directory);
        io.catalogx.core.execution.ResultStore.Artifact artifact;
        try (var writer = store.create(workspace, id, false, 4096)) {
            writer.columns(List.of(new QueryProvider.Column("a", "text")));
            writer.rows(
                    Arrays.asList(
                            List.of("中文"),
                            Collections.singletonList(null),
                            List.of("9223372036854775807")));
            artifact = writer.commit();
        }
        var page = new LocalResultStore(directory).page(workspace, id, 2, 1, false, artifact);
        assertNull(page.rows().get(0).get(0));
        assertEquals(
                "9223372036854775807",
                store.page(workspace, id, 3, 1, false, artifact).rows().get(0).get(0));
    }

    @Test
    void verifiedExportExposesGoodBlocksBeforeCheckingLaterBlocks() throws Exception {
        var store = new LocalResultStore(directory);
        String workspace = UUID.randomUUID().toString(), id = UUID.randomUUID().toString();
        io.catalogx.core.execution.ResultStore.Artifact artifact;
        try (var writer = store.create(workspace, id, true, 2 * 1024 * 1024)) {
            writer.columns(List.of(new QueryProvider.Column("value", "text")));
            writer.rows(Collections.nCopies(5, List.of("a".repeat(100_000))));
            artifact = writer.commit();
        }
        Path folder = directory.resolve(workspace);
        try (var file = new java.io.RandomAccessFile(folder.resolve(id + ".csv").toFile(), "rw")) {
            file.seek(300_000);
            file.writeByte('b');
        }
        try (var input = store.openCsv(workspace, id, artifact)) {
            assertEquals(256 * 1024, input.readNBytes(256 * 1024).length);
            assertThrows(java.io.IOException.class, input::read);
        }
        Files.write(folder.resolve(id + ".csv.chunks"), new byte[64]);
        assertThrows(DomainException.class, () -> store.openCsv(workspace, id, artifact));
    }

    @Test
    void quotaFailureAndAbortDoNotPublishPartialResults() throws Exception {
        String workspace = UUID.randomUUID().toString(), id = UUID.randomUUID().toString();
        var store = new LocalResultStore(directory);
        try (var writer = store.create(workspace, id, true, 1024)) {
            writer.columns(List.of(new QueryProvider.Column("a", "text")));
            assertThrows(
                    DomainException.class, () -> writer.rows(List.of(List.of("x".repeat(2000)))));
        }
        try (var files = Files.list(directory.resolve(workspace))) {
            assertEquals(0, files.count());
        }
        assertThrows(DomainException.class, () -> store.create("../escape", id, true, 1024));
    }

    @Test
    void retentionRemovesOnlyOldOwnedArtifactNames() throws Exception {
        var store = new LocalResultStore(directory);
        String workspace = UUID.randomUUID().toString(),
                old = UUID.randomUUID().toString(),
                fresh = UUID.randomUUID().toString();
        for (String id : List.of(old, fresh))
            try (var writer = store.create(workspace, id, true, 4096)) {
                writer.columns(List.of(new QueryProvider.Column("value", "text")));
                writer.rows(List.of(List.of("row")));
                writer.commit();
            }
        Path folder = directory.resolve(workspace),
                expired = folder.resolve(old + ".csv"),
                orphan =
                        folder.resolve(UUID.randomUUID() + ".jsonl." + UUID.randomUUID() + ".part"),
                unrelated = folder.resolve("operator-note.txt");
        Files.writeString(orphan, "incomplete");
        Files.writeString(unrelated, "keep");
        var past =
                java.nio.file.attribute.FileTime.from(java.time.Instant.now().minusSeconds(7200));
        for (Path file : List.of(expired, orphan, unrelated)) Files.setLastModifiedTime(file, past);
        store.sweep(java.time.Instant.now().minusSeconds(3600));
        assertFalse(Files.exists(expired));
        assertFalse(Files.exists(orphan));
        assertTrue(Files.exists(folder.resolve(fresh + ".csv")));
        assertTrue(Files.exists(unrelated));
        assertTrue(store.status().available());
    }
}

package io.catalogx.lance;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.spi.LanceSearch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class LanceDatasetsTest {
    @Test
    void rejectsLocationsOutsideTheWarehouseBeforeOpeningNativeData(@TempDir Path temporary)
            throws Exception {
        var warehouse = Files.createDirectory(temporary.resolve("warehouse"));
        var sibling = Files.createDirectory(temporary.resolve("warehouse-other"));
        var datasets = new LanceDatasets(warehouse, null);
        assertThrows(IllegalArgumentException.class, () -> datasets.run(sibling.toString(), null));
        assertThrows(IllegalArgumentException.class, () -> datasets.run("s3://bucket/key", null));
        assertThrows(IllegalArgumentException.class, () -> datasets.run("relative", null));
        assertThrows(
                IllegalArgumentException.class, () -> datasets.run(warehouse.toString(), null));
    }

    @Test
    void restrictsObjectStorageToOneBucketAndKeyPrefix() {
        var storage =
                new LanceObjectStore(
                        "s3://vectors/catalogx",
                        "https://s3.internal",
                        "us-east-1",
                        "example-key",
                        "example-secret",
                        "",
                        false);
        assertEquals(
                "s3://vectors/catalogx/tenant/index.lance",
                storage.resolve("s3://vectors/catalogx/tenant/index.lance"));
        assertEquals(
                "s3://vectors/catalogx/tenant/index.lance",
                storage.resolve("s3://vectors/catalogx/tenant/index.lance/"));
        for (String outside :
                List.of(
                        "s3://vectors/catalogx",
                        "s3://other/catalogx/table",
                        "s3://vectors/catalogx-other/table",
                        "s3://vectors/catalogx/../table",
                        "s3://vectors/catalogx/%2e%2e/table",
                        "s3://reader@vectors/catalogx/table",
                        "s3://vectors:8080/catalogx/table",
                        "s3://vectors/catalogx/table?endpoint=x")) {
            assertThrows(IllegalArgumentException.class, () -> storage.resolve(outside));
        }
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        new LanceObjectStore(
                                "s3://vectors/catalogx",
                                "http://s3.internal",
                                "us-east-1",
                                "example-key",
                                "example-secret",
                                "",
                                false));
    }

    @Test
    void rejectsUnboundedTopKAndNonFiniteVectors() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new LanceSearch.Input("vector", "id", List.of(0.1f), 21));
        assertThrows(
                IllegalArgumentException.class,
                () -> new LanceSearch.Input("vector", "id", List.of(Float.POSITIVE_INFINITY), 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new LanceSearch.Input("vector", "_distance", List.of(0.1f), 1));
    }
}

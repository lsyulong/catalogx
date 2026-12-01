package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.util.*;

class MetadataProjectionTest {
    @Test
    void preservesNativeColumnTypesWithoutIndexingNestedSecretsOrLocations() {
        var source =
                Map.of(
                        "columns",
                                List.of(
                                        Map.of(
                                                "name",
                                                "revenue",
                                                "type",
                                                Map.of(
                                                        "type",
                                                        "external",
                                                        "catalogString",
                                                        "numeric",
                                                        "password",
                                                        "hidden"),
                                                "autoIncrement",
                                                false,
                                                "defaultValue",
                                                Map.of(
                                                        "type",
                                                        "literal",
                                                        "dataType",
                                                        "null",
                                                        "value",
                                                        "NULL"))),
                        "properties", Map.of("password", "must-not-be-indexed"),
                        "storageLocations",
                                List.of(Map.of("name", "default", "uri", "s3://private/location")));
        var result = MetadataProjection.project(source, 0);
        var column = (Map<?, ?>) ((List<?>) result.get("columns")).getFirst();
        assertEquals(Map.of("type", "external", "catalogString", "numeric"), column.get("type"));
        assertEquals(false, column.get("autoIncrement"));
        assertEquals(
                Map.of("type", "literal", "dataType", "null", "value", "NULL"),
                column.get("defaultValue"));
        assertFalse(result.containsKey("properties"));
        assertFalse(result.toString().contains("hidden"));
        assertFalse(result.toString().contains("s3://"));
    }
}

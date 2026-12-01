package io.catalogx.server.runtime;

import java.util.*;

final class MetadataProjection {
    private MetadataProjection() {}

    private static final Set<String> FIELDS =
            Set.of(
                    "name",
                    "comment",
                    "type",
                    "dataType",
                    "catalogString",
                    "autoIncrement",
                    "nullable",
                    "columns",
                    "defaultValue",
                    "partitioning",
                    "sortOrders",
                    "distribution",
                    "storageLocations",
                    "locationName",
                    "uri",
                    "aliases",
                    "version",
                    "versions",
                    "modelVersions",
                    "returnType",
                    "functionType",
                    "deterministic",
                    "definitions",
                    "parameters",
                    "value",
                    "statistics",
                    "size",
                    "lastModified");

    static Map<String, Object> project(Map<?, ?> source, int depth) {
        if (depth > 6) return Map.of();
        Map<String, Object> result = new LinkedHashMap<>();
        source.forEach(
                (key, value) -> {
                    if (key instanceof String field && FIELDS.contains(field))
                        result.put(field, safe(value, depth + 1));
                });
        return result;
    }

    private static Object safe(Object value, int depth) {
        if (depth > 6) return "";
        if (value instanceof Map<?, ?> map) return project(map, depth);
        if (value instanceof List<?> list)
            return list.stream().limit(500).map(v -> safe(v, depth + 1)).toList();
        if (value instanceof String text) {
            if (text.contains("://")
                    || text.toLowerCase(Locale.ROOT)
                            .matches(".*(password|token|secret|credential|access_key).*"))
                return "[LOCATION_OR_SENSITIVE_VALUE]";
            return text.length() > 2000 ? text.substring(0, 2000) : text;
        }
        return value instanceof Number || value instanceof Boolean ? value : null;
    }
}

package io.catalogx.spi;

import java.util.List;
import java.util.Map;

/**
 * Versioned management contract. Operations are allowlisted; callers cannot choose arbitrary URLs.
 */
public interface MetadataProvider extends CatalogProvider {
    Manifest manifest();

    Reply invoke(Request request);

    record Manifest(
            String version, String source, String sourceSha256, List<Operation> operations) {
        public Manifest {
            operations = List.copyOf(operations);
        }
    }

    record Parameter(
            String name,
            String location,
            boolean required,
            boolean explode,
            Map<String, Object> schema) {}

    record Operation(
            String id,
            String category,
            String method,
            String path,
            String summary,
            List<Parameter> parameters,
            Map<String, Object> bodySchema,
            boolean bodyRequired,
            boolean readOnly,
            boolean available,
            String restriction) {}

    record Request(
            String operationId, Map<String, String> path, Map<String, Object> query, Object body) {
        public Request {
            path = path == null ? Map.of() : Map.copyOf(path);
            query = query == null ? Map.of() : Map.copyOf(query);
        }

        @Override
        public String toString() {
            return "MetadataRequest[operationId=" + operationId + ", payload=REDACTED]";
        }
    }

    record Reply(int upstreamStatus, Map<String, Object> document) {}
}

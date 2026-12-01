package io.catalogx.flink;

import org.apache.flink.core.execution.JobClient;
import org.apache.flink.shaded.jackson2.com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.flink.table.api.EnvironmentSettings;
import org.apache.flink.table.api.TableEnvironment;
import org.apache.flink.table.api.internal.TableEnvironmentInternal;
import org.apache.flink.table.operations.Operation;
import org.apache.flink.table.operations.SinkModifyOperation;
import org.apache.flink.table.operations.UseCatalogOperation;
import org.apache.flink.table.operations.UseDatabaseOperation;
import org.apache.flink.table.operations.ddl.CreateCatalogOperation;
import org.apache.flink.table.operations.ddl.CreateDatabaseOperation;
import org.apache.flink.table.operations.ddl.CreateTableOperation;
import org.apache.flink.table.operations.ddl.CreateViewOperation;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class TrackedBatch {
    private static final int MAX_EVENT_BYTES = 32_768;
    private static final int MAX_SQL_BYTES = 262_144;
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(10);
    private static final String PRODUCER = "urn:catalogx:flink:column-lineage";
    private static final String RUN_SCHEMA =
            "https://openlineage.io/spec/2-0-2/OpenLineage.json#/$defs/RunEvent";
    private static final String COLUMN_SCHEMA =
            "https://openlineage.io/spec/facets/1-2-0/ColumnLineageDatasetFacet.json#/$defs/ColumnLineageDatasetFacet";

    private TrackedBatch() {}

    public static void main(String[] args) throws Exception {
        if (args.length < 2
                || args.length > 66
                || !"run".equals(args[0]) && !"publish".equals(args[0]))
            throw new IllegalArgumentException(
                    "Use run EVENT_FILE INSERT_SQL [SETUP_SQL ...] or publish EVENT_FILE");
        Path eventFile = Path.of(args[1]);
        var collector = Collector.from(System.getenv());
        if ("publish".equals(args[0])) {
            if (args.length != 2) throw new IllegalArgumentException("Use publish EVENT_FILE");
            collector.publish(read(eventFile, MAX_EVENT_BYTES));
            return;
        }
        if (args.length < 3) throw new IllegalArgumentException("An INSERT SQL file is required");
        run(args, eventFile, collector);
    }

    private static void run(String[] args, Path eventFile, Collector collector) throws Exception {
        String namespace = required(System.getenv("FLINK_LINEAGE_NAMESPACE"), 128);
        String name = required(System.getenv("FLINK_LINEAGE_JOB"), 255);
        Files.createFile(eventFile);
        var env =
                (TableEnvironmentInternal)
                        TableEnvironment.create(EnvironmentSettings.inBatchMode());
        for (int i = 3; i < args.length; i++) {
            var setup = env.getParser().parse(sql(args[i]));
            if (setup.size() != 1 || !setupOperation(setup.get(0)))
                throw new IllegalArgumentException(
                        "Setup SQL must contain one supported CREATE or USE statement");
            env.executeInternal(setup.get(0)).await();
        }
        env.getConfig().set("pipeline.name", name);
        var statements = env.getParser().parse(sql(args[2]));
        if (statements.size() != 1
                || !(statements.get(0) instanceof SinkModifyOperation insert)
                || insert.isUpdate()
                || insert.isDelete()
                || insert.isOverwrite())
            throw new IllegalArgumentException(
                    "The tracked statement must be one batch INSERT INTO");
        var plan = ColumnLineage.capture(namespace, insert);
        if (plan.isEmpty())
            throw new IllegalArgumentException("The Flink plan has no supported catalog lineage");
        var lineage = plan.get();
        if (event(namespace, name, new UUID(0, 0).toString(), lineage).length
                > MAX_EVENT_BYTES - 16)
            throw new IllegalArgumentException(
                    "Flink lineage event exceeds the collector size limit");
        var result = env.executeInternal(List.of(insert));
        JobClient job =
                result.getJobClient()
                        .orElseThrow(() -> new IllegalStateException("Missing Flink job ID"));
        job.getJobExecutionResult().get();
        String runId = UUID.nameUUIDFromBytes(job.getJobID().getBytes()).toString();
        byte[] payload = event(namespace, name, runId, lineage);
        try (var out = FileChannel.open(eventFile, StandardOpenOption.WRITE)) {
            var bytes = ByteBuffer.wrap(payload);
            while (bytes.hasRemaining()) out.write(bytes);
            out.force(true);
        }
        collector.publish(payload);
    }

    private static boolean setupOperation(Operation operation) {
        return operation instanceof CreateCatalogOperation
                || operation instanceof CreateDatabaseOperation
                || operation instanceof CreateTableOperation
                || operation instanceof CreateViewOperation
                || operation instanceof UseCatalogOperation
                || operation instanceof UseDatabaseOperation;
    }

    private static byte[] event(
            String namespace, String name, String runId, ColumnLineage.Plan plan)
            throws IOException {
        var output = new LinkedHashMap<String, Object>();
        output.put("namespace", plan.target().namespace());
        output.put("name", plan.target().name());
        if (!plan.columns().isEmpty()) {
            var fields = new LinkedHashMap<String, Object>();
            plan.columns()
                    .forEach((field, origins) -> fields.put(field, Map.of("inputFields", origins)));
            output.put(
                    "facets",
                    Map.of(
                            "columnLineage",
                            Map.of(
                                    "_producer",
                                    PRODUCER,
                                    "_schemaURL",
                                    COLUMN_SCHEMA,
                                    "fields",
                                    fields)));
        }
        return new ObjectMapper()
                .writeValueAsBytes(
                        Map.of(
                                "eventType",
                                "COMPLETE",
                                "eventTime",
                                Instant.now().toString(),
                                "producer",
                                PRODUCER,
                                "schemaURL",
                                RUN_SCHEMA,
                                "run",
                                Map.of("runId", runId),
                                "job",
                                Map.of("name", name, "namespace", namespace),
                                "inputs",
                                plan.inputs(),
                                "outputs",
                                List.of(output)));
    }

    private static String sql(String file) throws IOException {
        return new String(read(Path.of(file), MAX_SQL_BYTES), StandardCharsets.UTF_8);
    }

    private static byte[] read(Path path, int limit) throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length == 0 || bytes.length > limit)
                throw new IllegalArgumentException("Input is empty or exceeds its size limit");
            return bytes;
        }
    }

    private static String required(String value, int limit) {
        if (value == null
                || value.isBlank()
                || value.length() > limit
                || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Missing or invalid Flink lineage setting");
        return value.strip();
    }

    private record Collector(URI endpoint, String token) {
        static Collector from(Map<String, String> env) {
            URI endpoint;
            try {
                endpoint = URI.create(required(env.get("FLINK_LINEAGE_URL"), 2048));
            } catch (IllegalArgumentException error) {
                throw new IllegalArgumentException("Invalid Flink lineage endpoint");
            }
            if (endpoint.getHost() == null
                    || endpoint.getUserInfo() != null
                    || endpoint.getRawQuery() != null
                    || endpoint.getRawFragment() != null
                    || !"/api/v1/lineage".equals(endpoint.getRawPath())
                    || !("https".equals(endpoint.getScheme())
                            || "http".equals(endpoint.getScheme())
                                    && "true".equals(env.get("FLINK_LINEAGE_ALLOW_HTTP"))))
                throw new IllegalArgumentException("Invalid Flink lineage endpoint");
            String token = required(env.get("FLINK_LINEAGE_TOKEN"), 128);
            if (!token.matches("[A-Za-z0-9_-]{32,128}"))
                throw new IllegalArgumentException("Invalid Flink lineage collection credential");
            return new Collector(endpoint, token);
        }

        void publish(byte[] event) throws IOException, InterruptedException {
            if (event.length > MAX_EVENT_BYTES)
                throw new IOException("Lineage event exceeds collector size limit");
            var request =
                    HttpRequest.newBuilder(endpoint)
                            .timeout(HTTP_TIMEOUT)
                            .header("Authorization", "Bearer " + token)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofByteArray(event))
                            .build();
            var client =
                    HttpClient.newBuilder()
                            .connectTimeout(HTTP_TIMEOUT)
                            .followRedirects(HttpClient.Redirect.NEVER)
                            .build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 201)
                    throw new IOException(
                            "Lineage collector returned HTTP " + response.statusCode());
            }
        }

        @Override
        public String toString() {
            return "Collector[REDACTED]";
        }
    }
}

package io.catalogx.plugins.swanlake;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.spi.*;

import org.apache.arrow.flight.*;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.*;
import org.apache.arrow.vector.types.pojo.*;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;

class FlightQueryClientTest {
    @Test
    void arrowDatesUseCalendarValuesInPreviewAndStreamingResults() throws Exception {
        var schema =
                new Schema(
                        List.of(
                                new Field(
                                        "day",
                                        FieldType.nullable(
                                                new ArrowType.Date(
                                                        org.apache.arrow.vector.types.DateUnit
                                                                .DAY)),
                                        null),
                                new Field(
                                        "millis",
                                        FieldType.nullable(
                                                new ArrowType.Date(
                                                        org.apache.arrow.vector.types.DateUnit
                                                                .MILLISECOND)),
                                        null)));
        var producer =
                new NoOpFlightProducer() {
                    @Override
                    public FlightInfo getFlightInfo(
                            CallContext context, FlightDescriptor descriptor) {
                        return new FlightInfo(
                                schema,
                                descriptor,
                                List.of(new FlightEndpoint(new Ticket(new byte[] {1}))),
                                -1,
                                3);
                    }

                    @Override
                    public void getStream(
                            CallContext context, Ticket ticket, ServerStreamListener listener) {
                        try (var allocator = new RootAllocator(1024 * 1024);
                                var root = VectorSchemaRoot.create(schema, allocator)) {
                            root.allocateNew();
                            var days = (DateDayVector) root.getVector("day");
                            var millis = (DateMilliVector) root.getVector("millis");
                            long epochDay = java.time.LocalDate.of(2026, 11, 1).toEpochDay();
                            days.setSafe(0, Math.toIntExact(epochDay));
                            millis.setSafe(0, epochDay * 86_400_000L);
                            days.setSafe(1, -1);
                            millis.setSafe(1, -86_400_000L);
                            days.setNull(2);
                            millis.setNull(2);
                            root.setRowCount(3);
                            listener.start(root);
                            listener.putNext();
                            listener.completed();
                        } catch (Exception error) {
                            listener.error(error);
                        }
                    }
                };
        List<List<String>> expected =
                List.of(
                        List.of("2026-11-01", "2026-11-01"),
                        List.of("1969-12-31", "1969-12-31"),
                        java.util.Arrays.asList(null, null));
        try (var allocator = new RootAllocator();
                var server =
                        FlightServer.builder(
                                        allocator,
                                        Location.forGrpcInsecure("127.0.0.1", 0),
                                        producer)
                                .build()
                                .start();
                var client = new FlightQueryClient("grpc://127.0.0.1:" + server.getPort())) {
            assertEquals(
                    expected,
                    client.execute(
                                    "SELECT fixture",
                                    100,
                                    Duration.ofSeconds(5),
                                    new QueryCancellation())
                            .rows());
            var streamed = new java.util.ArrayList<List<String>>();
            client.stream(
                    "dates",
                    new QueryProvider.StreamRequest(
                            "SELECT fixture", List.of(), 100, 65536, 2, Duration.ofSeconds(5)),
                    new QueryCancellation(),
                    new QueryProvider.BatchConsumer() {
                        public void columns(List<QueryProvider.Column> columns) {
                            assertEquals(2, columns.size());
                        }

                        public void rows(List<List<String>> rows) {
                            streamed.addAll(rows);
                        }
                    });
            assertEquals(expected, streamed);
        }
    }

    private static final Schema SCHEMA =
            new Schema(
                    List.of(
                            new Field("id", FieldType.nullable(new ArrowType.Int(64, true)), null),
                            new Field("label", FieldType.nullable(new ArrowType.Utf8()), null)));

    private static NoOpFlightProducer producer() {
        return new NoOpFlightProducer() {
            @Override
            public FlightInfo getFlightInfo(CallContext context, FlightDescriptor descriptor) {
                return new FlightInfo(
                        SCHEMA,
                        descriptor,
                        List.of(new FlightEndpoint(new Ticket(new byte[] {1}))),
                        -1,
                        3);
            }

            @Override
            public void getStream(
                    CallContext context, Ticket ticket, ServerStreamListener listener) {
                try (var allocator = new RootAllocator(1024 * 1024);
                        var root = VectorSchemaRoot.create(SCHEMA, allocator)) {
                    root.allocateNew();
                    var ids = (BigIntVector) root.getVector("id");
                    var labels = (VarCharVector) root.getVector("label");
                    ids.setSafe(0, Long.MAX_VALUE);
                    ids.setSafe(1, 2);
                    ids.setSafe(2, 3);
                    labels.setSafe(0, "中文".getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    labels.setNull(1);
                    labels.setSafe(2, new byte[] {65});
                    root.setRowCount(3);
                    listener.start(root);
                    listener.putNext();
                    listener.completed();
                } catch (Exception error) {
                    listener.error(error);
                }
            }
        };
    }

    @Test
    void streamingBudgetsUseBatchesAndInitializeEveryNewSession() throws Exception {
        var updates = new java.util.concurrent.atomic.AtomicInteger();
        try (var allocator = new RootAllocator()) {
            var base = producer();
            var producer =
                    new NoOpFlightProducer() {
                        @Override
                        public FlightInfo getFlightInfo(
                                CallContext context, FlightDescriptor descriptor) {
                            return base.getFlightInfo(context, descriptor);
                        }

                        @Override
                        public void getStream(
                                CallContext context, Ticket ticket, ServerStreamListener listener) {
                            base.getStream(context, ticket, listener);
                        }

                        @Override
                        public Runnable acceptPut(
                                CallContext context,
                                FlightStream stream,
                                StreamListener<PutResult> listener) {
                            return () -> {
                                updates.incrementAndGet();
                                byte[] data =
                                        org.apache.arrow.flight.sql.impl.FlightSql.DoPutUpdateResult
                                                .newBuilder()
                                                .setRecordCount(0)
                                                .build()
                                                .toByteArray();
                                try (var buffer = allocator.buffer(data.length)) {
                                    buffer.writeBytes(data);
                                    try (var result = PutResult.metadata(buffer)) {
                                        listener.onNext(result);
                                        listener.onCompleted();
                                    }
                                }
                            };
                        }
                    };
            try (var server =
                            FlightServer.builder(
                                            allocator,
                                            Location.forGrpcInsecure("127.0.0.1", 0),
                                            producer)
                                    .build()
                                    .start();
                    var client = new FlightQueryClient("grpc://127.0.0.1:" + server.getPort())) {
                for (int i = 0; i < 2; i++) {
                    var counts = new java.util.ArrayList<Integer>();
                    var result =
                            client.stream(
                                    "initialized-" + i,
                                    new QueryProvider.StreamRequest(
                                            "SELECT fixture",
                                            List.of("ATTACH fixture"),
                                            2,
                                            65536,
                                            1,
                                            Duration.ofSeconds(5)),
                                    new QueryCancellation(),
                                    new QueryProvider.BatchConsumer() {
                                        public void columns(List<QueryProvider.Column> columns) {
                                            assertEquals(2, columns.size());
                                        }

                                        public void rows(List<List<String>> rows) {
                                            counts.add(rows.size());
                                            assertTrue(rows.size() <= 1);
                                        }
                                    });
                    assertEquals(2, result.rows());
                    assertTrue(result.truncated());
                    assertEquals(List.of(1, 1), counts);
                    client.closeScope("initialized-" + i);
                }
                assertEquals(2, updates.get());
            }
        }
    }

    @Test
    void closingActiveClientCancelsFlightBeforeReleasingAllocator() throws Exception {
        var entered = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        var producer =
                new NoOpFlightProducer() {
                    @Override
                    public FlightInfo getFlightInfo(
                            CallContext context, FlightDescriptor descriptor) {
                        entered.countDown();
                        try {
                            while (!context.isCancelled()) Thread.sleep(10);
                            cancelled.countDown();
                        } catch (InterruptedException error) {
                            Thread.currentThread().interrupt();
                        }
                        throw CallStatus.CANCELLED.toRuntimeException();
                    }
                };
        try (var allocator = new RootAllocator();
                var server =
                        FlightServer.builder(
                                        allocator,
                                        Location.forGrpcInsecure("127.0.0.1", 0),
                                        producer)
                                .build()
                                .start()) {
            var client = new FlightQueryClient("grpc://127.0.0.1:" + server.getPort());
            var worker = Executors.newSingleThreadExecutor();
            try {
                var future =
                        worker.submit(
                                () ->
                                        assertThrows(
                                                ProviderException.class,
                                                () ->
                                                        client.execute(
                                                                "active",
                                                                "SELECT fixture",
                                                                1,
                                                                Duration.ofSeconds(5),
                                                                new QueryCancellation())));
                assertTrue(entered.await(3, TimeUnit.SECONDS));
                client.close();
                future.get(3, TimeUnit.SECONDS);
                assertTrue(cancelled.await(3, TimeUnit.SECONDS));
                assertThrows(
                        ProviderException.class,
                        () ->
                                client.execute(
                                        "new",
                                        "SELECT fixture",
                                        1,
                                        Duration.ofSeconds(1),
                                        new QueryCancellation()));
                client.close();
            } finally {
                worker.shutdownNow();
                client.close();
            }
        }
    }

    @Test
    void arrowStreamsPreserveNullsAndIntegerPrecision() throws Exception {
        try (var allocator = new RootAllocator();
                var server =
                        FlightServer.builder(
                                        allocator,
                                        Location.forGrpcInsecure("127.0.0.1", 0),
                                        producer())
                                .build()
                                .start();
                var client = new FlightQueryClient("grpc://127.0.0.1:" + server.getPort())) {
            var result =
                    client.execute(
                            "SELECT fixture", 100, Duration.ofSeconds(5), new QueryCancellation());
            assertEquals("9223372036854775807", result.rows().get(0).get(0));
            assertEquals("中文", result.rows().get(0).get(1));
            assertNull(result.rows().get(1).get(1));
            assertFalse(result.truncated());
        }
    }

    @Test
    void closingOneScopeReleasesCapacityWithoutClosingOtherScopes() throws Exception {
        try (var allocator = new RootAllocator();
                var server =
                        FlightServer.builder(
                                        allocator,
                                        Location.forGrpcInsecure("127.0.0.1", 0),
                                        producer())
                                .build()
                                .start();
                var client = new FlightQueryClient("grpc://127.0.0.1:" + server.getPort())) {
            for (int i = 0; i < 8; i++)
                client.execute(
                        "scope-" + i,
                        "SELECT fixture",
                        1,
                        Duration.ofSeconds(5),
                        new QueryCancellation());
            assertEquals(8, client.status("scope-0").openScopes());
            assertThrows(
                    ProviderException.class,
                    () ->
                            client.execute(
                                    "extra",
                                    "SELECT fixture",
                                    1,
                                    Duration.ofSeconds(5),
                                    new QueryCancellation()));
            client.closeScope("scope-0");
            assertFalse(client.status("scope-0").open());
            assertTrue(client.status("scope-1").open());
            client.execute(
                    "extra", "SELECT fixture", 1, Duration.ofSeconds(5), new QueryCancellation());
            assertEquals(8, client.status("extra").openScopes());
        }
    }

    @Test
    void previewStopsAtRowLimit() throws Exception {
        try (var allocator = new RootAllocator();
                var server =
                        FlightServer.builder(
                                        allocator,
                                        Location.forGrpcInsecure("127.0.0.1", 0),
                                        producer())
                                .build()
                                .start();
                var client = new FlightQueryClient("grpc://127.0.0.1:" + server.getPort())) {
            var result =
                    client.execute(
                            "SELECT fixture", 2, Duration.ofSeconds(5), new QueryCancellation());
            assertEquals(2, result.rows().size());
            assertTrue(result.truncated());
        }
    }

    @Test
    void cancellingBeforeRpcDoesNotExecuteQuery() throws Exception {
        try (var client = new FlightQueryClient("grpc://127.0.0.1:1")) {
            var cancellation = new QueryCancellation();
            cancellation.cancel();
            assertThrows(
                    ProviderException.class,
                    () -> client.execute("SELECT 1", 1, Duration.ofMillis(200), cancellation));
        }
    }

    @Test
    void deadlinesBoundUnreachableServers() throws Exception {
        try (var client = new FlightQueryClient("grpc://127.0.0.1:1")) {
            assertTimeoutPreemptively(
                    Duration.ofSeconds(3),
                    () ->
                            assertThrows(
                                    ProviderException.class,
                                    () ->
                                            client.execute(
                                                    "SELECT 1",
                                                    1,
                                                    Duration.ofMillis(150),
                                                    new QueryCancellation())));
        }
    }
}

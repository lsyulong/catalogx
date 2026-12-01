package io.catalogx.lance;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import io.catalogx.spi.LanceSearch;
import io.catalogx.spi.LanceSearch.WorkerRequest;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.concurrent.Semaphore;

public final class LanceWorker {
    private static final ObjectMapper JSON =
            new ObjectMapper(
                            JsonFactory.builder()
                                    .streamReadConstraints(
                                            StreamReadConstraints.builder()
                                                    .maxNestingDepth(12)
                                                    .maxNumberLength(128)
                                                    .build())
                                    .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                                    .build())
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

    private final byte[] authorization;
    private final LanceDatasets datasets;
    private final Semaphore slots = new Semaphore(2);

    private LanceWorker(String token, Path warehouse, LanceObjectStore objectStore)
            throws IOException {
        if (!token.matches("[a-zA-Z0-9_-]{32,128}"))
            throw new IllegalArgumentException(
                    "Set LANCE_WORKER_TOKEN to a dedicated service credential");
        authorization = ("Bearer " + token).getBytes(StandardCharsets.US_ASCII);
        datasets = new LanceDatasets(warehouse, objectStore);
    }

    public static void main(String[] args) throws IOException {
        var env = System.getenv();
        var objectStore = LanceObjectStore.from(env);
        String warehouse =
                env.getOrDefault("LANCE_WORKER_WAREHOUSE", objectStore == null ? "/warehouse" : "");
        var worker =
                new LanceWorker(
                        env.getOrDefault("LANCE_WORKER_TOKEN", ""),
                        warehouse.isBlank() ? null : Path.of(warehouse),
                        objectStore);
        var server = HttpServer.create(new InetSocketAddress(5190), 16);
        server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/search", worker::handle);
        server.start();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exchange.getRequestURI().getRawPath().equals("/search")
                    || !exchange.getRequestMethod().equals("POST")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            String header = exchange.getRequestHeaders().getFirst("Authorization");
            if (header == null
                    || header.length() > 135
                    || !MessageDigest.isEqual(
                            authorization, header.getBytes(StandardCharsets.UTF_8))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            if (!slots.tryAcquire()) {
                exchange.sendResponseHeaders(429, -1);
                return;
            }
            try {
                serve(exchange);
            } finally {
                slots.release();
            }
        }
    }

    private void serve(HttpExchange exchange) throws IOException {
        WorkerRequest request;
        try {
            byte[] payload =
                    exchange.getRequestBody().readNBytes(LanceSearch.MAX_REQUEST_BYTES + 1);
            if (payload.length > LanceSearch.MAX_REQUEST_BYTES) {
                exchange.sendResponseHeaders(413, -1);
                return;
            }
            request = JSON.readValue(payload, WorkerRequest.class);
            if (request == null) throw new IllegalArgumentException();
        } catch (IOException | IllegalArgumentException error) {
            exchange.sendResponseHeaders(400, -1);
            return;
        }
        byte[] reply;
        try {
            reply = JSON.writeValueAsBytes(datasets.run(request.location(), request.input()));
        } catch (IllegalArgumentException error) {
            exchange.sendResponseHeaders(422, -1);
            return;
        } catch (IOException | RuntimeException | LinkageError error) {
            exchange.sendResponseHeaders(503, -1);
            return;
        }
        if (reply.length > LanceSearch.MAX_REPLY_BYTES) {
            exchange.sendResponseHeaders(503, -1);
            return;
        }
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, reply.length);
        exchange.getResponseBody().write(reply);
    }
}

package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;

import io.catalogx.core.DomainException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

class SemanticModelClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SemanticAnalysis.Selection PREVIOUS =
            new SemanticAnalysis.Selection("revenue", "");
    private static final List<SemanticSql.AgentMetric> OPTIONS =
            List.of(new SemanticSql.AgentMetric("revenue", List.of("sales"), List.of("region")));
    private final AtomicReference<String> request = new AtomicReference<>();
    private final AtomicReference<String> response = new AtomicReference<>();
    private final AtomicInteger status = new AtomicInteger(200);
    private final AtomicInteger redirectHits = new AtomicInteger();
    private HttpServer http;
    private String endpoint;
    private SemanticModelClient model;

    @BeforeEach
    void start() throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext(
                "/v1/chat/completions",
                exchange -> {
                    try (exchange) {
                        request.set(
                                new String(
                                        exchange.getRequestBody().readAllBytes(),
                                        StandardCharsets.UTF_8));
                        if (status.get() == 307)
                            exchange.getResponseHeaders().set("Location", "/redirected");
                        byte[] reply = response.get().getBytes(StandardCharsets.UTF_8);
                        exchange.sendResponseHeaders(status.get(), reply.length);
                        exchange.getResponseBody().write(reply);
                    }
                });
        http.createContext(
                "/redirected",
                exchange -> {
                    try (exchange) {
                        redirectHits.incrementAndGet();
                        exchange.sendResponseHeaders(204, -1);
                    }
                });
        http.start();
        endpoint = "http://127.0.0.1:" + http.getAddress().getPort() + "/v1/chat/completions";
        model = new SemanticModelClient(endpoint, "poc-model", "", false);
    }

    @AfterEach
    void stop() {
        http.stop(0);
    }

    @Test
    void includesOnlyTheApprovedOptionsAndPreviousSelection() throws IOException {
        answer("{\"metric\":\"revenue\",\"dimension\":\"region\"}");
        assertEquals(
                new SemanticAnalysis.Selection("revenue", "region"),
                model.resolve("Break it down", OPTIONS, PREVIOUS));
        var envelope = JSON.readTree(request.get());
        var context = JSON.readTree(envelope.path("messages").path(1).path("content").asText());
        assertEquals(3, context.size());
        assertEquals("Break it down", context.path("question").asText());
        assertEquals("revenue", context.path("previous").path("metric").asText());
        assertEquals("region", context.path("options").path(0).path("dimensions").path(0).asText());
        assertEquals("json_schema", envelope.path("response_format").path("type").asText());
        var dimensionChoices =
                envelope.at("/response_format/json_schema/schema/properties/dimension/enum");
        assertEquals("region", dimensionChoices.path(0).asText());
        assertEquals("", dimensionChoices.path(1).textValue());
        assertFalse(
                SemanticAnalysis.allows(
                        OPTIONS, new SemanticAnalysis.Selection("revenue", "country")));
        assertFalse(SemanticAnalysis.allows(OPTIONS, new SemanticAnalysis.Selection("other", "")));
    }

    @Test
    void handlesClarificationAndRejectsUnsupportedReplyFields() throws IOException {
        answer("{\"metric\":\"\",\"dimension\":\"\"}");
        assertEquals("", model.resolve("Which one?", OPTIONS, PREVIOUS).metric());
        answer("{\"metric\":\"revenue\",\"dimension\":\"\",\"note\":\"extra\"}");
        assertEquals(
                502,
                assertThrows(DomainException.class, () -> model.resolve("Sales", OPTIONS, PREVIOUS))
                        .status());
        answer("{\"metric\":\"revenue\",\"dimension\":");
        assertEquals(
                502,
                assertThrows(DomainException.class, () -> model.resolve("Sales", OPTIONS, PREVIOUS))
                        .status());
    }

    @Test
    void capsReplyAndNeverFollowsRedirects() {
        response.set("x".repeat(33_000));
        assertEquals(
                503,
                assertThrows(DomainException.class, () -> model.resolve("Sales", OPTIONS, PREVIOUS))
                        .status());
        status.set(307);
        response.set("redirect");
        assertEquals(
                503,
                assertThrows(DomainException.class, () -> model.resolve("Sales", OPTIONS, PREVIOUS))
                        .status());
        assertEquals(0, redirectHits.get());
        assertThrows(
                IllegalArgumentException.class,
                () -> new SemanticModelClient(endpoint, "poc-model", "secret", true));
    }

    private void answer(String content) throws IOException {
        response.set(
                JSON.writeValueAsString(
                        Map.of(
                                "choices",
                                List.of(
                                        Map.of(
                                                "finish_reason",
                                                "stop",
                                                "message",
                                                Map.of("content", content))))));
    }
}

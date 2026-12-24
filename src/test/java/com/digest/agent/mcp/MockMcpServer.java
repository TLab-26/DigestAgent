package com.digest.agent.mcp;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

public final class MockMcpServer implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final HttpServer server;
    private final String expectedBearerToken;
    private final List<Map<String, String>> listUpdatesCalls = new CopyOnWriteArrayList<>();
    private String status = "Open";
    private String latestUpdate = "DEMO-1: текущий статус Open";

    public MockMcpServer(int port) throws IOException {
        this(port, null);
    }

    public MockMcpServer(int port, String expectedBearerToken) throws IOException {
        this.expectedBearerToken = expectedBearerToken;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/mcp", this::handle);
        server.createContext("/demo/status", this::changeStatus);
        server.start();
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        try (var mock = new MockMcpServer(8091)) {
            System.out.println(mock.endpoint());
            new CountDownLatch(1).await();
        }
    }

    public URI endpoint() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
    }

    public List<Map<String, String>> listUpdatesCalls() {
        return List.copyOf(listUpdatesCalls);
    }

    private void changeStatus(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("POST")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            String next = new String(exchange.getRequestBody().readNBytes(64), StandardCharsets.UTF_8).strip();
            if (!Set.of("Open", "In Progress", "Done").contains(next)) {
                exchange.sendResponseHeaders(400, -1);
                return;
            }
            if (!status.equals(next)) {
                latestUpdate = "DEMO-1: статус изменился с %s на %s".formatted(status, next);
                status = next;
            }
            exchange.sendResponseHeaders(204, -1);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!exchange.getRequestMethod().equals("POST")) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            if (expectedBearerToken != null) {
                String auth = exchange.getRequestHeaders().getFirst("Authorization");
                if (!Objects.equals("Bearer " + expectedBearerToken, auth)) {
                    exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer");
                    exchange.sendResponseHeaders(401, -1);
                    return;
                }
            }
            var request = JSON.readTree(exchange.getRequestBody());
            var id = request.get("id");
            if (id == null) {
                exchange.sendResponseHeaders(202, -1);
                return;
            }
            var response = JSON.createObjectNode().put("jsonrpc", "2.0");
            response.set("id", id);
            switch (request.path("method").asString()) {
                case "initialize" -> response.putPOJO("result", Map.of(
                        "protocolVersion", "2025-06-18",
                        "capabilities", Map.of("tools", Map.of()),
                        "serverInfo", Map.of("name", "mock-issues", "version", "1.0")));
                case "tools/list" -> response.putPOJO("result", Map.of("tools", List.of(Map.of(
                        "name", "list_updates",
                        "description", "Lists sample issue updates",
                        "inputSchema", Map.of("type", "object", "properties", Map.of(
                                "from", Map.of("type", "string", "format", "date-time"),
                                "to", Map.of("type", "string", "format", "date-time")))))));
                case "tools/call" -> {
                    if ("list_updates".equals(request.path("params").path("name").asString())) {
                        var args = request.path("params").path("arguments");
                        listUpdatesCalls.add(Map.of(
                                "from", args.path("from").asString(""),
                                "to", args.path("to").asString("")
                        ));
                        response.putPOJO("result", Map.of("content", List.of(Map.of(
                                "type", "text", "text", latestUpdate))));
                    } else {
                        response.putPOJO("error", Map.of("code", -32602, "message", "Unknown tool"));
                    }
                }
                default -> response.putPOJO("error", Map.of("code", -32601, "message", "Unknown method"));
            }
            byte[] body = JSON.writeValueAsBytes(response);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

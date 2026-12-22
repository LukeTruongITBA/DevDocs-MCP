package com.devdocs.mcp.kb.search;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

/** Stands in for the DevDocs AI gateway and records what it was asked. */
class FakeDevDocs implements AutoCloseable {

    record Received(String path, List<String> parameters, String body) {
    }

    private final HttpServer server;
    private final List<Received> requests = new CopyOnWriteArrayList<>();
    private volatile int status;
    private volatile String body;
    private volatile Duration delay;
    private volatile boolean cutOff;

    FakeDevDocs() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            try (exchange) {
                String query = exchange.getRequestURI().getRawQuery();
                requests.add(new Received(
                        exchange.getRequestURI().getPath(),
                        query == null ? List.of() : Arrays.stream(query.split("&"))
                                .map(pair -> URLDecoder.decode(pair, StandardCharsets.UTF_8)).toList(),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                if (cutOff) {
                    // Announces more bytes than it sends, then stalls and closes the connection.
                    exchange.sendResponseHeaders(status, bytes.length + 100);
                    exchange.getResponseBody().write(bytes);
                    exchange.getResponseBody().flush();
                    Thread.sleep(delay);
                } else {
                    Thread.sleep(delay);
                    exchange.sendResponseHeaders(status, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    void answer(int status, String body) {
        this.requests.clear();
        this.status = status;
        this.body = body;
        this.delay = Duration.ZERO;
        this.cutOff = false;
    }

    void answerAfter(Duration delay) {
        answer(200, "{}");
        this.delay = delay;
    }

    /** Sends the start of an answer, waits, then drops the connection. */
    void cutOffAnswerAfter(Duration delay) {
        answer(200, "{\"rerankedResults\":[");
        this.delay = delay;
        this.cutOff = true;
    }

    List<Received> requests() {
        return requests;
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}

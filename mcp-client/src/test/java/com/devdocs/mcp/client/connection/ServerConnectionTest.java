package com.devdocs.mcp.client.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.devdocs.mcp.client.connection.ServerStatus.State;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Runs the checks one by one, so nothing here depends on the check interval. */
@ExtendWith(OutputCaptureExtension.class)
class ServerConnectionTest {

    private final int port = TestMcpServer.freePort();
    private final AtomicInteger openedSessions = new AtomicInteger();
    private final ServerConnection connection = new ServerConnection("test-server", () -> {
        openedSessions.incrementAndGet();
        return open("");
    });
    private final Set<String> receivedRequests = ConcurrentHashMap.newKeySet();

    @AfterEach
    void closeConnection() {
        connection.close();
    }

    @Test
    void negotiatesProtocolVersionAndCapabilities() {
        assertThat(connection.status().state()).isEqualTo(State.CONNECTING);
        ServerCapabilities offered = ServerCapabilities.builder().tools(true).resources(false, true).build();

        try (TestMcpServer server = start("1.0", offered)) {
            connection.check();
        }

        ServerStatus status = connection.status();
        assertThat(status.state()).isEqualTo(State.CONNECTED);
        assertThat(status.protocolVersion()).matches("\\d{4}-\\d{2}-\\d{2}");
        assertThat(status.server()).isEqualTo(new ServerStatus.Server("test", "1.0"));
        assertThat(status.capabilities().tools().listChanged()).isTrue();
        assertThat(status.capabilities().resources()).isNotNull();
        assertThat(status.capabilities().prompts()).isNull();
        assertThat(status.problem()).isNull();
    }

    @Test
    void keepsTheSessionWhileTheServerIsUp() {
        try (TestMcpServer server = start("1.0", TestMcpServer.tools())) {
            connection.check();
            ServerStatus first = connection.status();
            connection.check();

            assertThat(connection.status().since()).isEqualTo(first.since());
            assertThat(openedSessions).hasValue(1);
        }
    }

    @Test
    void connectsWhenTheServerStartsLater(CapturedOutput output) {
        connection.check();
        ServerStatus down = connection.status();
        connection.check();

        assertThat(down.state()).isEqualTo(State.UNAVAILABLE);
        assertThat(down.problem()).isEqualTo("The server cannot be reached.");
        assertThat(down.capabilities()).isNull();
        assertThat(connection.status().since()).isEqualTo(down.since());
        assertThat(output.getAll()).containsOnlyOnce("test-server is unavailable");

        try (TestMcpServer server = start("1.0", TestMcpServer.tools())) {
            connection.check();
            assertThat(connection.status().state()).isEqualTo(State.CONNECTED);
        }
    }

    @Test
    void reconnectsAfterAnOutageAndNegotiatesAgain() {
        try (TestMcpServer server = start("1.0", TestMcpServer.tools())) {
            connection.check();
        }
        connection.check();
        assertThat(connection.status().state()).isEqualTo(State.UNAVAILABLE);
        assertThat(connection.status().server()).isNull();

        ServerCapabilities changed = ServerCapabilities.builder().tools(true).prompts(true).build();
        try (TestMcpServer server = start("2.0", changed)) {
            connection.check();

            assertThat(connection.status().state()).isEqualTo(State.CONNECTED);
            assertThat(connection.status().server().version()).isEqualTo("2.0");
            assertThat(connection.status().capabilities().prompts()).isNotNull();
        }
    }

    @Test
    void opensNewSessionWhenTheServerRestartedBetweenTwoChecks() {
        try (TestMcpServer server = start("1.0", TestMcpServer.tools())) {
            connection.check();
        }

        try (TestMcpServer server = start("2.0", TestMcpServer.tools())) {
            connection.check();

            assertThat(connection.status().state()).isEqualTo(State.CONNECTED);
            assertThat(connection.status().server().version()).isEqualTo("2.0");
            assertThat(openedSessions).hasValue(2);
        }
    }

    @RepeatedTest(20)
    void reconnectsReliably() {
        for (String version : new String[] {"1.0", "2.0"}) {
            try (TestMcpServer server = start(version, TestMcpServer.tools())) {
                connection.check();
                assertThat(connection.status().state()).isEqualTo(State.CONNECTED);
                assertThat(connection.status().server().version()).isEqualTo(version);
            }
        }
    }

    @Test
    void reportsServerThatDoesNotAnswer() throws IOException {
        // Accepts connections, but nothing reads from them.
        try (ServerSocket silent = new ServerSocket(port, 5, InetAddress.getByName("127.0.0.1"))) {
            connection.check();
        }

        assertThat(connection.status().state()).isEqualTo(State.UNAVAILABLE);
        assertThat(connection.status().problem()).isEqualTo("The server did not answer in time.");
    }

    @Test
    void refusesUnknownProtocolVersion() throws IOException {
        String answer = """
                {"jsonrpc":"2.0","id":"%s","result":{"protocolVersion":"1999-01-01","capabilities":{},
                 "serverInfo":{"name":"old","version":"0"}}}""";
        AtomicInteger requests = answerEverything(200, answer);

        connection.check();

        assertThat(connection.status().state()).isEqualTo(State.UNAVAILABLE);
        assertThat(connection.status().problem()).contains("handshake");
        assertThat(requests).hasValueGreaterThan(0);
    }

    @Test
    void doesNotFloodServerThatHasNoMcpEndpoint() throws Exception {
        AtomicInteger requests = answerEverything(404, "not found");

        connection.check();
        Thread.sleep(500);

        assertThat(connection.status().state()).isEqualTo(State.UNAVAILABLE);
        assertThat(requests).hasValueLessThan(10);
    }

    @Test
    void doesNotPileUpHttpClientsDuringAnOutage() {
        connection.check();
        long before = httpClientThreads();

        for (int attempt = 0; attempt < 30; attempt++) {
            connection.check();
        }

        assertThat(connection.status().state()).isEqualTo(State.UNAVAILABLE);
        // Two more are fine: the last clients may still be shutting down.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                assertThat(httpClientThreads()).isLessThanOrEqualTo(before + 2));
    }

    @Test
    void keepsTryingAfterAnError(CapturedOutput output) {
        AtomicInteger attempts = new AtomicInteger();
        ServerConnection failing = new ServerConnection("test-server", () -> {
            if (attempts.incrementAndGet() == 1) {
                throw new Error("unable to create native thread");
            }
            return open("");
        });

        failing.check();

        assertThat(failing.status().state()).isEqualTo(State.UNAVAILABLE);
        assertThat(output.getAll()).contains("test-server is unavailable", "unable to create native thread");
        try (TestMcpServer server = start("1.0", TestMcpServer.tools())) {
            failing.check();
            assertThat(failing.status().state()).isEqualTo(State.CONNECTED);
            failing.close();
        }
    }

    @ParameterizedTest
    @CsvSource({"'', /mcp", "/, /mcp", "/kb, /kb/mcp", "/kb/, /kb/mcp"})
    void keepsThePathOfTheConfiguredUrl(String path, String endpoint) throws IOException {
        answerEverything(500, "failure");

        assertThatThrownBy(() -> open(path)).isInstanceOf(RuntimeException.class);

        assertThat(receivedRequests).contains("POST " + endpoint)
                .allSatisfy(request -> assertThat(request).endsWith(" " + endpoint));
    }

    @Test
    void endsTheSessionOnTheServerWhenItIsClosed() throws IOException {
        answerEverything(200, """
                {"jsonrpc":"2.0","id":"%s","result":{"protocolVersion":"2025-11-25","capabilities":{},
                 "serverInfo":{"name":"test","version":"1"}}}""");
        connection.check();
        assertThat(connection.status().state()).isEqualTo(State.CONNECTED);

        connection.close();

        await().atMost(Duration.ofSeconds(5)).until(() -> receivedRequests.contains("DELETE /mcp"));
    }

    private ServerSession open(String path) {
        return ServerSession.open(
                URI.create("http://127.0.0.1:" + port + path), Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    private static long httpClientThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().matches("HttpClient-.*-SelectorManager"))
                .count();
    }

    private TestMcpServer start(String version, ServerCapabilities capabilities) {
        return new TestMcpServer(port, "test", version, capabilities);
    }

    /** Answers like a web server that is not an MCP server, or not a compatible one. Stops with the JVM. */
    private AtomicInteger answerEverything(int status, String template) throws IOException {
        AtomicInteger requests = new AtomicInteger();
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        http.createContext("/", exchange -> {
            requests.incrementAndGet();
            receivedRequests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath());
            String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String id = request.replaceAll("(?s).*\"id\"\\s*:\\s*\"([^\"]+)\".*", "$1");
            byte[] body = template.formatted(id).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.getResponseHeaders().add("Mcp-Session-Id", "test-session");
            exchange.sendResponseHeaders(status, body.length);
            try (exchange) {
                exchange.getResponseBody().write(body);
            }
        });
        http.start();
        return requests;
    }
}

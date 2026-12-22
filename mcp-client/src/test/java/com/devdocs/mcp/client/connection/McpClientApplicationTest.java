package com.devdocs.mcp.client.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.awaitility.Awaitility.await;

import com.devdocs.mcp.client.McpClientApplication;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The whole application with two configured servers, of which only mcp-kb-server runs at first. */
@SpringBootTest(classes = McpClientApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class McpClientApplicationTest {

    private static final int KB_PORT = TestMcpServer.freePort();
    private static final int TOOLS_PORT = TestMcpServer.freePort();
    private static final TestMcpServer KB = new TestMcpServer(KB_PORT, "kb", "1.0", TestMcpServer.tools());
    private static final TestGovernance GOVERNANCE = new TestGovernance();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JsonMapper jsonMapper;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("MCP_KB_SERVER_URL", () -> "http://127.0.0.1:" + KB_PORT);
        registry.add("MCP_TOOLS_URL", () -> "http://127.0.0.1:" + TOOLS_PORT);
        registry.add("MCP_GOVERNANCE_URL", GOVERNANCE::url);
        registry.add("MCP_CLIENT_SECRET", () -> "test-secret");
        registry.add("MCP_CHECK_INTERVAL", () -> "200ms");
    }

    @AfterAll
    static void stopServer() {
        KB.close();
        GOVERNANCE.close();
    }

    @Test
    void usesTheAvailableServerAndConnectsToTheOtherWhenItStarts() {
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(server(0).path("state").asString()).isEqualTo("CONNECTED");
            assertThat(server(1).path("state").asString()).isEqualTo("UNAVAILABLE");
        });
        assertThat(server(0).path("name").asString()).isEqualTo("mcp-kb-server");
        assertThat(server(0).path("protocol_version").asString()).isNotEmpty();
        assertThat(server(0).at("/server/name").asString()).isEqualTo("kb");
        assertThat(server(0).at("/capabilities/tools").isObject()).isTrue();
        assertThat(server(1).path("name").asString()).isEqualTo("mcp-tools");
        assertThat(server(1).path("problem").asString()).isEqualTo("The server cannot be reached.");
        assertThat(GOVERNANCE.requests()).contains(
                "grant_type=client_credentials&resource=mcp-kb-server&scope=tools:search_knowledge",
                "grant_type=client_credentials&resource=mcp-tools&scope=tools:web_search");
        assertThat(get("/actuator/health")).contains("\"status\":\"UP\"");

        try (TestMcpServer tools = new TestMcpServer(TOOLS_PORT, "tools", "1.0", TestMcpServer.tools())) {
            await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                    assertThat(server(1).path("state").asString()).isEqualTo("CONNECTED"));
            assertThat(server(0).path("state").asString()).isEqualTo("CONNECTED");
        }

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(server(1).path("state").asString()).isEqualTo("UNAVAILABLE"));
        assertThat(server(0).path("state").asString()).isEqualTo("CONNECTED");
    }

    @Test
    void listensOnLoopbackOnly() throws Exception {
        List<Inet4Address> externalAddresses = NetworkInterface.networkInterfaces()
                .flatMap(NetworkInterface::inetAddresses)
                .filter(address -> !address.isLoopbackAddress())
                .filter(Inet4Address.class::isInstance)
                .map(Inet4Address.class::cast)
                .toList();
        assumeThat(externalAddresses).isNotEmpty();

        assertThat(externalAddresses).allSatisfy(address -> {
            try (Socket socket = new Socket()) {
                assertThatThrownBy(() -> socket.connect(new InetSocketAddress(address, port), 1000))
                        .isInstanceOf(IOException.class);
            }
        });
    }

    private JsonNode server(int index) {
        return jsonMapper.readTree(get("/api/servers")).path(index);
    }

    private String get(String path) {
        try (HttpClient client = HttpClient.newHttpClient()) {
            URI uri = URI.create("http://localhost:" + port + path);
            return client.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString()).body();
        } catch (IOException | InterruptedException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

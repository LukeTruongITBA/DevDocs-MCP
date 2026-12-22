package com.devdocs.mcp.common;

import static org.assertj.core.api.Assertions.assertThat;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What every MCP server must do with access tokens. Each server runs these tests in a subclass. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(OutputCaptureExtension.class)
public abstract class AccessControlContract {

    /** The service behind the tool. A refused call must not reach it. */
    protected static final FakeUpstream UPSTREAM = new FakeUpstream();
    private static final String OTHER_SERVER = "some-other-server";

    private final String server;
    private final String tool;
    private final String scope;
    private final String upstreamAnswer;

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JsonMapper jsonMapper;

    /** @param upstreamAnswer lets a call of the tool succeed */
    protected AccessControlContract(String server, String tool, String upstreamAnswer) {
        this.server = server;
        this.tool = tool;
        this.scope = "tools:" + tool;
        this.upstreamAnswer = upstreamAnswer;
    }

    @DynamicPropertySource
    static void trustTestTokens(DynamicPropertyRegistry registry) {
        TestTokens.trustedBy(registry);
    }

    @BeforeEach
    void answerSearches() {
        UPSTREAM.answer(200, upstreamAnswer);
    }

    @Test
    void allowsCallWithTheScopeOfTheTool() {
        CallToolResult result = callTool(TestTokens.token(server, scope));

        assertThat(result.isError()).isFalse();
        assertThat(UPSTREAM.requests()).hasSize(1);
    }

    @ParameterizedTest
    @MethodSource
    void deniesCallOutsideTheScopeOfTheToken(String[] scopes, CapturedOutput output) {
        CallToolResult result = callTool(TestTokens.token(server, scopes));

        assertThat(result.isError()).isTrue();
        JsonNode error = jsonMapper.valueToTree(result.structuredContent()).path("error");
        assertThat(error.path("code").asString()).isEqualTo("FORBIDDEN");
        assertThat(error.path("retryable").asBoolean()).isFalse();
        assertThat(error.at("/details/required_scope").asString()).isEqualTo(scope);
        assertThat(UPSTREAM.requests()).isEmpty();
        assertThat(output.getAll()).contains(tool + " failed: code=FORBIDDEN");
    }

    Stream<Arguments> deniesCallOutsideTheScopeOfTheToken() {
        return Stream.of(new String[] {}, new String[] {"tools:another_tool"}, new String[] {tool, scope + "2"})
                .map(scopes -> Arguments.of((Object) scopes));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void refusesRequestWithoutValidToken(String problem, String token, CapturedOutput output) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString("""
                        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{
                          "protocolVersion":"2025-06-18","capabilities":{},
                          "clientInfo":{"name":"test","version":"0.0.1"}}}"""));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }

        HttpResponse<String> response;
        try (HttpClient client = HttpClient.newHttpClient()) {
            response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(
                challenge -> assertThat(challenge).startsWith("Bearer"));
        assertThat(response.headers().firstValue("Mcp-Session-Id")).isEmpty();
        assertThat(output.getAll()).contains("Request refused: method=POST");
        if (token != null) {
            assertThat(output.getAll()).doesNotContain(token);
        }
    }

    Stream<Arguments> refusesRequestWithoutValidToken() {
        return Stream.of(
                Arguments.of("no token", null),
                Arguments.of("not a token", "abc"),
                Arguments.of("expired", TestTokens.expired(server, scope)),
                Arguments.of("for another server", TestTokens.token(OTHER_SERVER, scope)),
                Arguments.of("from another issuer", TestTokens.fromOtherIssuer(server, scope)),
                Arguments.of("signed with another key", TestTokens.forged(server, scope)));
    }

    private CallToolResult callTool(String token) {
        try (McpSyncClient client = client(port, token)) {
            client.initialize();
            return client.callTool(new CallToolRequest(tool, Map.of("query", "bean")));
        }
    }

    /** An MCP client that sends the token with every request. */
    public static McpSyncClient client(int port, String token) {
        return McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
                        .httpRequestCustomizer((request, method, uri, body, context) ->
                                request.setHeader("Authorization", "Bearer " + token))
                        .build())
                .build();
    }
}

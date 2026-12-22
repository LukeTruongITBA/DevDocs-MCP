package com.devdocs.mcp.client.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TokenClientTest {

    @Test
    void asksForTokenForOneServerWithItsScopes() {
        try (TestGovernance governance = new TestGovernance()) {
            AccessToken token = client(governance.url()).fetch("mcp-tools", Set.of("tools:web_search"));

            assertThat(token.value()).isEqualTo("test-token");
            assertThat(token.expiresAt()).isBetween(Instant.now().plusSeconds(290), Instant.now().plusSeconds(300));
            assertThat(token.toString()).doesNotContain("test-token");
            assertThat(governance.requests()).containsExactly(
                    "grant_type=client_credentials&resource=mcp-tools&scope=tools:web_search");
            // "mcp-client:test-secret" in Base64
            assertThat(governance.credentials()).containsExactly("Basic bWNwLWNsaWVudDp0ZXN0LXNlY3JldA==");
        }
    }

    /** mcp-governance decodes the credentials, as OAuth 2.0 requires (RFC 6749, section 2.3.1). */
    @Test
    void encodesSpecialCharactersInTheSecret() {
        try (TestGovernance governance = new TestGovernance()) {
            client(governance.url(), "a+b/c%41=").fetch("mcp-tools", Set.of());

            assertThat(governance.credentials()).containsExactly("Basic " + Base64.getEncoder()
                    .encodeToString("mcp-client:a%2Bb%2Fc%2541%3D".getBytes(StandardCharsets.UTF_8)));
        }
    }

    @Test
    void reportsRefusal() {
        try (TestGovernance governance = new TestGovernance()) {
            governance.answer(401, "{\"error\":\"invalid_client\"}");

            assertThatExceptionOfType(TokenException.class)
                    .isThrownBy(() -> client(governance.url()).fetch("mcp-tools", Set.of()))
                    .withMessageContaining("refused").withMessageContaining("401");
        }
    }

    @Test
    void reportsUnusableAnswer() {
        try (TestGovernance governance = new TestGovernance()) {
            governance.answer(200, "{}");

            assertThatExceptionOfType(TokenException.class)
                    .isThrownBy(() -> client(governance.url()).fetch("mcp-tools", Set.of()))
                    .withMessageContaining("unusable");
        }
    }

    @Test
    void reportsThatGovernanceIsDown() {
        URI nobody = URI.create("http://127.0.0.1:" + TestMcpServer.freePort());

        assertThatExceptionOfType(TokenException.class)
                .isThrownBy(() -> client(nobody).fetch("mcp-tools", Set.of()))
                .withMessageContaining("did not answer");
    }

    @Test
    void needsSecretAndDoesNotRevealIt() {
        URI url = URI.create("http://localhost");

        assertThatIllegalStateException()
                .isThrownBy(() -> new McpClientProperties.Token(url, "mcp-client", " "))
                .withMessageContaining("MCP_CLIENT_SECRET");
        assertThat(new McpClientProperties.Token(url, "mcp-client", "test-secret").toString())
                .doesNotContain("test-secret");
    }

    private static TokenClient client(URI url) {
        return client(url, "test-secret");
    }

    private static TokenClient client(URI url, String secret) {
        return new TokenClient(new McpClientProperties(Map.of(),
                new McpClientProperties.Token(url, "mcp-client", secret),
                Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1)));
    }
}

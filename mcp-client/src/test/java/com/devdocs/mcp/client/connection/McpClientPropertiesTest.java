package com.devdocs.mcp.client.connection;

import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class McpClientPropertiesTest {

    /** Spring turns a blank setting into null. */
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"/mcp", "localhost:8092"})
    void refusesServerWithoutUsableUrl(URI url) {
        Map<String, McpClientProperties.Server> servers =
                Map.of("mcp-tools", new McpClientProperties.Server(url, Set.of()));
        McpClientProperties.Token token =
                new McpClientProperties.Token(URI.create("http://localhost"), "mcp-client", "test-secret");
        Duration second = Duration.ofSeconds(1);

        assertThatIllegalStateException()
                .isThrownBy(() -> new McpClientProperties(servers, token, second, second, second))
                .withMessageContaining("mcp-tools");
    }
}

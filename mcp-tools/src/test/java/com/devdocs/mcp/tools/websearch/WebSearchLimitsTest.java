package com.devdocs.mcp.tools.websearch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import com.devdocs.mcp.common.FakeUpstream;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Behaviour that depends on settings: the rate limit and the missing API key. */
class WebSearchLimitsTest {

    private final JsonMapper jsonMapper = JsonMapper.shared();

    @BeforeEach
    void allowTheTool() {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("test", null, "SCOPE_tools:web_search"));
    }

    @AfterEach
    void forgetTheCaller() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void refusesSearchesAboveTheLimitWithoutCallingTheProvider() {
        try (FakeUpstream tavily = new FakeUpstream()) {
            tavily.answer(200, "{\"results\":[]}");
            WebSearchTool tool = tool(tavily, "key", 2);

            assertThat(call(tool, "").isError()).isTrue();
            assertThat(call(tool, "one").isError()).isFalse();
            assertThat(call(tool, "two").isError()).isFalse();
            CallToolResult refused = call(tool, "three");

            assertThat(refused.isError()).isTrue();
            JsonNode error = error(refused);
            assertThat(error.path("code").asString()).isEqualTo("RATE_LIMITED");
            assertThat(error.path("retryable").asBoolean()).isTrue();
            assertThat(error.at("/details/retry_after_seconds").asInt()).isBetween(50, 60);
            // The invalid call did not count.
            assertThat(tavily.requests()).hasSize(2);
        }
    }

    @Test
    void waitsAsLongAsTheProviderAsksWithoutCallingItAgain() {
        try (FakeUpstream tavily = new FakeUpstream()) {
            tavily.answer(429, "{}", Map.of("Retry-After", "600"));
            WebSearchTool tool = tool(tavily, "key", 5);

            JsonNode first = error(call(tool, "one"));
            JsonNode second = error(call(tool, "two"));

            assertThat(first.at("/details/retry_after_seconds").asInt()).isEqualTo(600);
            assertThat(second.path("code").asString()).isEqualTo("RATE_LIMITED");
            assertThat(second.at("/details/retry_after_seconds").asInt()).isBetween(590, 600);
            assertThat(tavily.requests()).hasSize(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"secret\u0001key", "secret\u200bkey", "secret key", "secret\nkey", "secret-ü"})
    void refusesToStartWithMalformedApiKeyWithoutRevealingIt(String apiKey) {
        assertThatIllegalStateException()
                .isThrownBy(() -> new TavilyClient(properties("http://localhost", apiKey, 1)))
                .withMessageContaining("TAVILY_API_KEY")
                .withMessageNotContaining("secret")
                .withNoCause();
    }

    @Test
    void usesKeylessModeWithoutApiKey() {
        try (FakeUpstream tavily = new FakeUpstream()) {
            tavily.answer(200, "{\"results\":[]}");

            call(tool(tavily, " ", 5), "query");

            FakeUpstream.Received request = tavily.requests().getFirst();
            assertThat(request.headers().getFirst("X-Tavily-Access-Mode")).isEqualTo("keyless");
            assertThat(request.headers()).doesNotContainKey("Authorization");
        }
    }

    @Test
    void settingsDoNotRevealTheApiKey() {
        assertThat(properties("http://localhost", "secret-key", 1).toString()).doesNotContain("secret-key");
    }

    private WebSearchTool tool(FakeUpstream tavily, String apiKey, int requestsPerMinute) {
        WebSearchProperties properties = properties(tavily.url(), apiKey, requestsPerMinute);
        return new WebSearchTool(new TavilyClient(properties), properties, jsonMapper);
    }

    private JsonNode error(CallToolResult result) {
        return jsonMapper.valueToTree(result.structuredContent()).path("error");
    }

    private static WebSearchProperties properties(String url, String apiKey, int requestsPerMinute) {
        return new WebSearchProperties(
                URI.create(url), apiKey, Duration.ofSeconds(1), Duration.ofSeconds(1), requestsPerMinute);
    }

    private static CallToolResult call(WebSearchTool tool, String query) {
        return tool.specification().callHandler()
                .apply(null, new CallToolRequest("web_search", Map.of("query", query)));
    }
}

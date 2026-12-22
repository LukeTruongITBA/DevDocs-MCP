package com.devdocs.mcp.kb.search;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import com.devdocs.mcp.common.FakeUpstream;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the tool the way a real client does: MCP over Streamable HTTP. */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SearchKnowledgeToolTest {

    private static final FakeUpstream DEV_DOCS = new FakeUpstream();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JsonMapper jsonMapper;

    private McpSyncClient client;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("devdocs.base-url", DEV_DOCS::url);
        registry.add("devdocs.read-timeout", () -> "1s");
    }

    @BeforeEach
    void connect() throws IOException {
        DEV_DOCS.answer(200, resource("devdocs/retrieve-ok.json"));
        client = McpClient.sync(HttpClientStreamableHttpTransport.builder("http://localhost:" + port).build())
                .build();
        client.initialize();
    }

    @AfterEach
    void disconnect() {
        client.close();
    }

    @AfterAll
    static void stopFake() {
        DEV_DOCS.close();
    }

    @Test
    void listsToolWithDescribedSchema() {
        List<Tool> tools = client.listTools().tools();

        assertThat(tools).extracting(Tool::name).containsExactly("search_knowledge");
        Tool tool = tools.getFirst();
        assertThat(tool.description()).isNotBlank();
        assertThat(tool.annotations().readOnlyHint()).isTrue();

        JsonNode schema = jsonMapper.valueToTree(tool.inputSchema());
        assertThat(schema.path("required")).extracting(JsonNode::asString).containsExactly("query");
        assertThat(schema.path("properties").propertyNames())
                .containsExactlyInAnyOrder("query", "filter", "top_k");
        assertThat(schema.path("properties"))
                .allSatisfy(property -> assertThat(property.path("description").asString()).isNotBlank());
    }

    @Test
    void returnsChunksWithCitations() {
        CallToolResult result = call(Map.of("query", "  How do I create a bean?  "));

        assertThat(result.isError()).isFalse();
        JsonNode json = structured(result);
        assertThat(json.path("result_count").asInt()).isEqualTo(2);
        assertThat(json.path("ranking").asString()).isEqualTo("cross-encoder");

        JsonNode webPdf = json.at("/results/0");
        assertThat(webPdf.path("rank").asInt()).isEqualTo(1);
        assertThat(webPdf.path("content").asString()).isEqualTo("Add a business method to the session bean.");
        assertThat(webPdf.at("/citation/title").asString()).isEqualTo("firstcup.pdf");
        assertThat(webPdf.at("/citation/source").asString()).startsWith("https://docs.oracle.com/");
        assertThat(webPdf.at("/citation/version").asString()).isEqualTo("1");
        assertThat(webPdf.at("/citation/page").asInt()).isEqualTo(30);
        assertThat(webPdf.at("/citation/fetch_date").asString()).startsWith("2026-11-27");
        assertThat(webPdf.at("/citation/chunk_id").asInt()).isEqualTo(152);

        JsonNode uploadedPdf = json.at("/results/1");
        assertThat(uploadedPdf.at("/citation/page").asInt()).isEqualTo(4);
        assertThat(uploadedPdf.at("/citation").has("fetch_date")).isFalse();
    }

    @Test
    void sendsSameJsonAsTextForClientsWithoutStructuredContent() {
        CallToolResult result = call(Map.of("query", "bean"));

        String text = ((TextContent) result.content().getFirst()).text();
        assertThat(jsonMapper.readTree(text)).isEqualTo(structured(result));
    }

    @Test
    void searchesCurrentVersionsWithDefaultTopKWhenOnlyQueryIsGiven() {
        Map<String, Object> arguments = new HashMap<>();
        arguments.put("query", " bean ");
        arguments.put("filter", null);
        arguments.put("top_k", null);

        CallToolResult result = call(arguments);

        FakeUpstream.Received request = DEV_DOCS.requests().getFirst();
        assertThat(request.path()).isEqualTo("/api/query/retrieve");
        assertThat(request.parameters()).containsExactly("filter=is_current:eq:true", "filterMode=AND");
        assertThat(jsonMapper.readTree(request.body()))
                .isEqualTo(jsonMapper.readTree("{\"query\":\"bean\",\"topK\":5}"));
        assertThat(structured(result).at("/applied_filter/conditions/0/field").asString()).isEqualTo("is_current");
    }

    @Test
    void passesFilterThroughUnchangedEvenWithReservedCharacters() {
        String value = "https://example.org/a b?x=1&filter=page:eq:1#{y}+%20";

        call(Map.of("query", "bean", "top_k", 20, "filter", Map.of("mode", "OR", "conditions", List.of(
                condition("source", "prefix", value),
                condition("page", "in", "1,2,3")))));

        FakeUpstream.Received request = DEV_DOCS.requests().getFirst();
        assertThat(request.parameters()).containsExactly(
                "filter=source:prefix:" + value, "filter=page:in:1,2,3", "filterMode=OR");
        assertThat(jsonMapper.readTree(request.body()).path("topK").asInt()).isEqualTo(20);
    }

    @Test
    void returnsEmptyListWhenNothingMatches() {
        DEV_DOCS.answer(200, "{\"rerankedResults\":[]}");

        CallToolResult result = call(Map.of("query", "bean"));

        assertThat(result.isError()).isFalse();
        assertThat(structured(result).path("result_count").asInt()).isZero();
        assertThat(structured(result).path("results").isArray()).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void rejectsInvalidInputWithoutCallingDevDocs(
            String name, Map<String, Object> arguments, String expectedField) {
        CallToolResult result = call(arguments);

        JsonNode error = error(result);
        assertThat(error.path("code").asString()).isEqualTo("INVALID_INPUT");
        assertThat(error.path("retryable").asBoolean()).isFalse();
        assertThat(error.at("/details/problems")).anySatisfy(problem -> {
            assertThat(problem.path("field").asString()).isEqualTo(expectedField);
            assertThat(problem.path("problem").asString()).isNotBlank();
        });
        assertThat(DEV_DOCS.requests()).isEmpty();
    }

    static Stream<Arguments> rejectsInvalidInputWithoutCallingDevDocs() {
        return Stream.of(
                arguments("missing query", Map.of(), "/query"),
                arguments("blank query", Map.of("query", "  "), "/query"),
                arguments("empty query", Map.of("query", ""), "/query"),
                arguments("query of Unicode whitespace", Map.of("query", "\u2003\u3000"), "/query"),
                arguments("query too long", Map.of("query", "x".repeat(1001)), "/query"),
                arguments("query not a string", Map.of("query", 5), "/query"),
                arguments("top_k too small", Map.of("query", "q", "top_k", 0), "/top_k"),
                arguments("top_k too large", Map.of("query", "q", "top_k", 21), "/top_k"),
                arguments("top_k not an integer", Map.of("query", "q", "top_k", "five"), "/top_k"),
                arguments("unknown argument", Map.of("query", "q", "limit", 3), "/limit"),
                arguments("filter without conditions",
                        Map.of("query", "q", "filter", Map.of("mode", "AND")), "/filter/conditions"),
                arguments("empty conditions",
                        Map.of("query", "q", "filter", Map.of("conditions", List.of())), "/filter/conditions"),
                arguments("too many conditions",
                        Map.of("query", "q", "filter", Map.of("conditions", IntStream.range(0, 11)
                                .mapToObj(i -> condition("page", "eq", "1")).toList())), "/filter/conditions"),
                arguments("unknown filter field",
                        Map.of("query", "q", "filter", Map.of("conditions",
                                List.of(condition("content", "eq", "x")))), "/filter/conditions/0/field"),
                arguments("unknown filter mode",
                        Map.of("query", "q", "filter", Map.of("mode", "XOR", "conditions",
                                List.of(condition("page", "eq", "1")))), "/filter/mode"));
    }

    @Test
    void reportsEveryProblemAtOnce() {
        CallToolResult result = call(Map.of("query", " ", "top_k", 99));

        assertThat(error(result).at("/details/problems")).extracting(problem -> problem.path("field").asString())
                .containsExactlyInAnyOrder("/query", "/top_k");
    }

    @Test
    void explainsFilterThatDevDocsRejects() {
        DEV_DOCS.answer(400, """
                {"error":"Invalid metadata filter",
                 "details":["filter #1: invalid value for page, expected positive integer"],
                 "validFields":{"page":{"operators":["eq"],"value":"positive integer"}}}""");

        CallToolResult result = call(Map.of("query", "bean", "filter",
                Map.of("conditions", List.of(condition("page", "eq", "abc")))));

        JsonNode error = error(result);
        assertThat(error.path("code").asString()).isEqualTo("INVALID_FILTER");
        assertThat(error.at("/details/problems/0").asString()).contains("invalid value for page");
        assertThat(error.at("/details/valid_fields/page/value").asString()).isEqualTo("positive integer");
    }

    @ParameterizedTest
    @CsvSource({
            "400, UPSTREAM_ERROR, false",
            "404, UPSTREAM_ERROR, false",
            "500, UPSTREAM_ERROR, false",
            "502, UPSTREAM_UNAVAILABLE, true",
            "503, UPSTREAM_UNAVAILABLE, true",
            "504, UPSTREAM_TIMEOUT, true"})
    void mapsDevDocsFailuresWithoutLeakingTheirBody(
            int status, String code, boolean retryable, CapturedOutput output) {
        DEV_DOCS.answer(status, "{\"error\":\"internal-host:5432 refused\"}");

        CallToolResult result = call(Map.of("query", "bean"));

        assertThat(error(result).path("code").asString()).isEqualTo(code);
        assertThat(error(result).path("retryable").asBoolean()).isEqualTo(retryable);
        assertThat(structured(result).toString()).doesNotContain("internal-host");
        assertThat(output.getAll()).contains("search_knowledge failed: code=" + code).doesNotContain("internal-host");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"not json", "{}", "[]", "{\"rerankedResults\":[{}]}"})
    void reportsUnusableAnswer(String body) {
        DEV_DOCS.answer(200, body);

        assertThat(error(call(Map.of("query", "bean"))).path("code").asString()).isEqualTo("UPSTREAM_ERROR");
    }

    @Test
    void reportsTimeout() {
        DEV_DOCS.answerAfter(Duration.ofSeconds(3));

        JsonNode error = error(call(Map.of("query", "bean")));

        assertThat(error.path("code").asString()).isEqualTo("UPSTREAM_TIMEOUT");
        assertThat(error.path("retryable").asBoolean()).isTrue();
    }

    @ParameterizedTest(name = "stalls for {0} s: {1}")
    @CsvSource({"3, UPSTREAM_TIMEOUT", "0, UPSTREAM_UNAVAILABLE"})
    void reportsAnswerThatStopsHalfwayAsRetryable(int stallSeconds, String code) {
        DEV_DOCS.cutOffAnswerAfter(Duration.ofSeconds(stallSeconds));

        JsonNode error = error(call(Map.of("query", "bean")));

        assertThat(error.path("code").asString()).isEqualTo(code);
        assertThat(error.path("retryable").asBoolean()).isTrue();
    }

    @Test
    void explainsFilterThatIsTooLongForDevDocs() {
        DEV_DOCS.answer(414, "");

        JsonNode error = error(call(Map.of("query", "bean", "filter",
                Map.of("conditions", List.of(condition("source", "eq", "x".repeat(2048)))))));

        assertThat(error.path("code").asString()).isEqualTo("INVALID_FILTER");
        assertThat(error.path("message").asString()).contains("too long");
    }

    private CallToolResult call(Map<String, Object> arguments) {
        return client.callTool(new CallToolRequest("search_knowledge", arguments));
    }

    private JsonNode structured(CallToolResult result) {
        return jsonMapper.valueToTree(result.structuredContent());
    }

    private JsonNode error(CallToolResult result) {
        assertThat(result.isError()).isTrue();
        return structured(result).path("error");
    }

    private static Map<String, Object> condition(String field, String operator, String value) {
        return Map.of("field", field, "operator", operator, "value", value);
    }

    private static String resource(String path) throws IOException {
        return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
    }
}

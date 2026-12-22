package com.devdocs.mcp.kb.search;

import com.devdocs.mcp.kb.devdocs.DevDocsClient;
import com.devdocs.mcp.kb.devdocs.RetrieveResponse;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code search_knowledge} tool. Failures are returned as tool results with
 * {@code isError=true}, as MCP recommends, so the calling model can read and correct them.
 */
@Component
public class SearchKnowledgeTool {

    static final String NAME = "search_knowledge";

    private static final String DESCRIPTION = """
            Searches the DevDocs AI knowledge base (Java and Spring documentation: uploaded PDFs, web pages \
            and repository docs) and returns the most relevant text chunks, best match first. \
            Each chunk has citation metadata (title, source, version, page) to quote in the answer. \
            It returns source text, not a finished answer. An empty result list means nothing matched.""";

    private static final Logger log = LoggerFactory.getLogger(SearchKnowledgeTool.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final DevDocsClient devDocsClient;
    private final JsonMapper jsonMapper;
    private final SearchArgumentsParser argumentsParser;
    private final Tool definition;

    public SearchKnowledgeTool(DevDocsClient devDocsClient, JsonMapper jsonMapper) throws IOException {
        this.devDocsClient = devDocsClient;
        this.jsonMapper = jsonMapper;
        JsonNode schema;
        try (InputStream input = new ClassPathResource("tools/search_knowledge.schema.json").getInputStream()) {
            schema = jsonMapper.readTree(input);
        }
        this.argumentsParser = new SearchArgumentsParser(schema, jsonMapper);
        this.definition = new Tool.Builder()
                .name(NAME)
                .title("Search the DevDocs AI knowledge base")
                .description(DESCRIPTION)
                .inputSchema(jsonMapper.convertValue(schema, MAP))
                .annotations(ToolAnnotations.builder()
                        .readOnlyHint(true)
                        .destructiveHint(false)
                        .idempotentHint(true)
                        .openWorldHint(false)
                        .build())
                .build();
    }

    public Tool definition() {
        return definition;
    }

    public CallToolResult call(CallToolRequest call) {
        long start = System.nanoTime();
        try {
            SearchRequest request = argumentsParser.parse(call.arguments());
            RetrieveResponse response = devDocsClient.retrieve(request);
            SearchResult result = SearchResult.of(request, response);
            log.info("{} ok: queryLength={}, conditions={}, topK={}, results={}, ranking={}, durationMs={}",
                    NAME, request.query().length(), request.filter().conditions().size(), request.topK(),
                    result.resultCount(), result.ranking(), elapsedMs(start));
            return toResult(result, false);
        } catch (SearchKnowledgeException exception) {
            log.warn("{} failed: code={}, message={}, durationMs={}, cause={}",
                    NAME, exception.code(), exception.getMessage(), elapsedMs(start),
                    exception.getCause() == null ? "none" : exception.getCause().toString());
            return failure(exception.code(), exception.getMessage(), exception.details());
        } catch (RuntimeException exception) {
            log.error("{} failed: code={}, durationMs={}",
                    NAME, ErrorCode.INTERNAL_ERROR, elapsedMs(start), exception);
            return failure(ErrorCode.INTERNAL_ERROR, "The search failed unexpectedly.", Map.of());
        }
    }

    private CallToolResult failure(ErrorCode code, String message, Map<String, Object> details) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code.name());
        error.put("message", message);
        error.put("retryable", code.retryable());
        if (!details.isEmpty()) {
            error.put("details", details);
        }
        return toResult(Map.of("error", error), true);
    }

    /** The JSON is also sent as text for clients that do not read structured content. */
    private CallToolResult toResult(Object payload, boolean isError) {
        Map<String, Object> structured = jsonMapper.convertValue(payload, MAP);
        return CallToolResult.builder()
                .structuredContent(structured)
                .addTextContent(jsonMapper.writeValueAsString(structured))
                .isError(isError)
                .build();
    }

    private static long elapsedMs(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}

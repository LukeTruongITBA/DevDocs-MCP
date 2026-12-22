package com.devdocs.mcp.kb.search;

import com.devdocs.mcp.common.JsonSchemaTool;
import com.devdocs.mcp.kb.devdocs.DevDocsClient;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The {@code search_knowledge} tool. */
@Component
public class SearchKnowledgeTool extends JsonSchemaTool {

    private static final String DESCRIPTION = """
            Searches the DevDocs AI knowledge base (Java and Spring documentation: uploaded PDFs, web pages \
            and repository docs) and returns the most relevant text chunks, best match first. \
            Each chunk has citation metadata (title, source, version, page) to quote in the answer. \
            It returns source text, not a finished answer. An empty result list means nothing matched.""";

    private final DevDocsClient devDocsClient;

    public SearchKnowledgeTool(DevDocsClient devDocsClient, JsonMapper jsonMapper) {
        super("search_knowledge", "Search the DevDocs AI knowledge base", DESCRIPTION,
                ToolAnnotations.builder()
                        .readOnlyHint(true)
                        .destructiveHint(false)
                        .idempotentHint(true)
                        .openWorldHint(false)
                        .build(),
                jsonMapper);
        this.devDocsClient = devDocsClient;
    }

    @Override
    protected Output run(JsonNode arguments) {
        SearchRequest request = SearchRequest.from(arguments);
        SearchResult result = SearchResult.of(request, devDocsClient.retrieve(request));
        return new Output(result, "queryLength=%d, conditions=%d, topK=%d, results=%d, ranking=%s".formatted(
                request.query().length(), request.filter().conditions().size(), request.topK(),
                result.resultCount(), result.ranking()));
    }
}

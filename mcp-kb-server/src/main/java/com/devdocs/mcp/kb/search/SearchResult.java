package com.devdocs.mcp.kb.search;

import com.devdocs.mcp.kb.devdocs.RetrieveResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy;
import tools.jackson.databind.annotation.JsonNaming;

/** What a successful {@code search_knowledge} call returns. */
@JsonNaming(SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SearchResult(
        String query,
        SearchRequest.Filter appliedFilter,
        String ranking,
        int resultCount,
        List<Hit> results) {

    @JsonNaming(SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Hit(int rank, String content, Double rerankScore, Double similarity, Citation citation) {
    }

    /** Everything needed to cite the chunk. Page is absent for web pages, fetch date for uploaded PDFs. */
    @JsonNaming(SnakeCaseStrategy.class)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Citation(
            String title,
            String source,
            String version,
            Integer page,
            String fetchDate,
            Long documentId,
            Long versionId,
            Long chunkId,
            Integer chunkIndex) {
    }

    static SearchResult of(SearchRequest request, RetrieveResponse response) {
        List<Hit> hits = new ArrayList<>();
        for (RetrieveResponse.RerankedChunk result : response.rerankedResults()) {
            RetrieveResponse.Chunk chunk = result.chunk();
            hits.add(new Hit(hits.size() + 1, chunk.content(), result.rerankScore(), chunk.similarity(),
                    citation(chunk)));
        }
        String ranking = response.reranking() == null ? null : response.reranking().strategy();
        return new SearchResult(request.query(), request.filter(), ranking, hits.size(), hits);
    }

    private static Citation citation(RetrieveResponse.Chunk chunk) {
        Map<String, Object> metadata = chunk.metadata() == null ? Map.of() : chunk.metadata();
        return new Citation(chunk.documentTitle(), chunk.sourceUri(), chunk.versionLabel(), page(chunk, metadata),
                metadata.get("fetch_date") instanceof String fetchDate ? fetchDate : null,
                chunk.documentId(), chunk.versionId(), chunk.id(), chunk.chunkIndex());
    }

    /** Uploaded PDFs have a page column. PDFs fetched from the web keep the page in their metadata. */
    private static Integer page(RetrieveResponse.Chunk chunk, Map<String, Object> metadata) {
        if (chunk.pageNumber() != null) {
            return chunk.pageNumber();
        }
        return metadata.get("page") instanceof Map<?, ?> page
                && page.get("pdf_page_number") instanceof Number number ? number.intValue() : null;
    }
}

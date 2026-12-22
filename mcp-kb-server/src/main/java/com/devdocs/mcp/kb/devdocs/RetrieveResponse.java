package com.devdocs.mcp.kb.devdocs;

import java.util.List;
import java.util.Map;

/** The parts of the DevDocs AI {@code POST /api/query/retrieve} response that this server uses. */
public record RetrieveResponse(List<RerankedChunk> rerankedResults, Reranking reranking) {

    public record RerankedChunk(Chunk chunk, Double rerankScore) {
    }

    public record Chunk(
            Long id,
            Long versionId,
            Long documentId,
            String documentTitle,
            String versionLabel,
            String sourceUri,
            Integer chunkIndex,
            String content,
            Integer pageNumber,
            Map<String, Object> metadata,
            Double similarity) {
    }

    /** {@code strategy} is {@code cross-encoder}, or {@code vector-order} when the reranker failed. */
    public record Reranking(String strategy) {
    }
}

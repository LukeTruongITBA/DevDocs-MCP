package com.devdocs.mcp.kb.devdocs;

import com.devdocs.mcp.common.ErrorCode;
import com.devdocs.mcp.common.ToolException;
import com.devdocs.mcp.common.UpstreamClient;
import com.devdocs.mcp.kb.search.SearchRequest;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the DevDocs AI (Epic 1) retrieval pipeline through its gateway. */
@Component
public class DevDocsClient {

    private final UpstreamClient upstream;
    private final JsonMapper jsonMapper;

    public DevDocsClient(DevDocsProperties properties, JsonMapper jsonMapper) {
        this.upstream = new UpstreamClient("DevDocs AI",
                properties.baseUrl(), properties.connectTimeout(), properties.readTimeout());
        this.jsonMapper = jsonMapper;
    }

    /**
     * Runs the full pipeline: normalization, vector search, filter, reranking.
     *
     * @throws ToolException when DevDocs AI rejects the request, fails or cannot be reached
     */
    public RetrieveResponse retrieve(SearchRequest request) {
        RetrieveResponse response = upstream.call(
                client -> client.post()
                        .uri(builder -> retrieveUri(builder, request.filter()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(Map.of("query", request.query(), "topK", request.topK()))
                        .retrieve()
                        .body(RetrieveResponse.class),
                this::knownFailure);
        if (response.rerankedResults() == null
                || response.rerankedResults().stream().anyMatch(result -> result.chunk() == null)) {
            throw upstream.unusableAnswer(null);
        }
        return response;
    }

    /** Values go in as URI variables, so characters such as {@code &}, {@code +} and {@code #} are encoded. */
    private static URI retrieveUri(UriBuilder builder, SearchRequest.Filter filter) {
        builder.path("/api/query/retrieve");
        List<Object> variables = new ArrayList<>();
        for (SearchRequest.Condition condition : filter.conditions()) {
            builder.queryParam("filter", "{filter" + variables.size() + "}");
            variables.add(condition.field() + ":" + condition.operator() + ":" + condition.value());
        }
        return builder.queryParam("filterMode", filter.mode()).build(variables.toArray());
    }

    private Optional<ToolException> knownFailure(RestClientResponseException exception) {
        return switch (exception.getStatusCode().value()) {
            case 400 -> Optional.of(fromBadRequest(exception));
            // Filters travel in the URL, and the gateway limits its length.
            case 414 -> Optional.of(new ToolException(ErrorCode.INVALID_FILTER,
                    "The filter is too long. Use fewer conditions or shorter values.", exception));
            default -> Optional.empty();
        };
    }

    /** DevDocs AI explains invalid filters. That explanation lets the caller correct the call. */
    private ToolException fromBadRequest(RestClientResponseException exception) {
        JsonNode body;
        try {
            body = jsonMapper.readTree(exception.getResponseBodyAsByteArray());
        } catch (JacksonException notJson) {
            return upstream.unusableAnswer(exception);
        }
        if (body == null || !body.path("validFields").isObject()) {
            return new ToolException(ErrorCode.UPSTREAM_ERROR, "DevDocs AI rejected the request.", exception);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("problems", jsonMapper.convertValue(body.path("details"), Object.class));
        details.put("valid_fields", jsonMapper.convertValue(body.path("validFields"), Object.class));
        return new ToolException(ErrorCode.INVALID_FILTER, "The filter is not valid. See details.", details);
    }
}

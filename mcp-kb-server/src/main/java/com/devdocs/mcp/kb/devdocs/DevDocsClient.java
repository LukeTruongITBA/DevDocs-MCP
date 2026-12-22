package com.devdocs.mcp.kb.devdocs;

import com.devdocs.mcp.kb.search.ErrorCode;
import com.devdocs.mcp.kb.search.SearchKnowledgeException;
import com.devdocs.mcp.kb.search.SearchRequest;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Calls the DevDocs AI (Epic 1) retrieval pipeline through its gateway. */
@Component
public class DevDocsClient {

    private final RestClient restClient;
    private final Duration readTimeout;
    private final JsonMapper jsonMapper;

    public DevDocsClient(DevDocsProperties properties, JsonMapper jsonMapper) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.connectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.readTimeout());
        this.restClient = RestClient.builder()
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .build();
        this.readTimeout = properties.readTimeout();
        this.jsonMapper = jsonMapper;
    }

    /**
     * Runs the full pipeline: normalization, vector search, filter, reranking.
     *
     * @throws SearchKnowledgeException when DevDocs AI rejects the request, fails or cannot be reached
     */
    public RetrieveResponse retrieve(SearchRequest request) {
        long start = System.nanoTime();
        RetrieveResponse response;
        try {
            response = restClient.post()
                    .uri(builder -> retrieveUri(builder, request.filter()))
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(Map.of("query", request.query(), "topK", request.topK()))
                    .retrieve()
                    .body(RetrieveResponse.class);
        } catch (RestClientResponseException exception) {
            throw fromStatus(exception);
        } catch (RestClientException exception) {
            boolean outOfTime = System.nanoTime() - start >= readTimeout.toNanos();
            throw fromFailedExchange(exception, outOfTime);
        }
        if (response == null || response.rerankedResults() == null
                || response.rerankedResults().stream().anyMatch(result -> result.chunk() == null)) {
            throw unusableAnswer(null);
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

    private SearchKnowledgeException fromStatus(RestClientResponseException exception) {
        int status = exception.getStatusCode().value();
        if (status == 400) {
            return fromBadRequest(exception);
        }
        if (status == 414) {
            // Filters travel in the URL, and the gateway limits its length.
            return new SearchKnowledgeException(ErrorCode.INVALID_FILTER,
                    "The filter is too long. Use fewer conditions or shorter values.", exception);
        }
        if (status == 504) {
            return new SearchKnowledgeException(ErrorCode.UPSTREAM_TIMEOUT,
                    "DevDocs AI did not answer in time.", exception);
        }
        if (status == 502 || status == 503) {
            return new SearchKnowledgeException(ErrorCode.UPSTREAM_UNAVAILABLE,
                    "DevDocs AI is not available.", exception);
        }
        return new SearchKnowledgeException(ErrorCode.UPSTREAM_ERROR,
                "DevDocs AI failed with HTTP status " + status + ".", exception);
    }

    /** DevDocs AI explains invalid filters. That explanation lets the caller correct the call. */
    private SearchKnowledgeException fromBadRequest(RestClientResponseException exception) {
        JsonNode body;
        try {
            body = jsonMapper.readTree(exception.getResponseBodyAsByteArray());
        } catch (JacksonException notJson) {
            return unusableAnswer(exception);
        }
        if (body == null || !body.path("validFields").isObject()) {
            return new SearchKnowledgeException(ErrorCode.UPSTREAM_ERROR,
                    "DevDocs AI rejected the request.", exception);
        }
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("problems", jsonMapper.convertValue(body.path("details"), Object.class));
        details.put("valid_fields", jsonMapper.convertValue(body.path("validFields"), Object.class));
        return new SearchKnowledgeException(ErrorCode.INVALID_FILTER,
                "The filter is not valid. See details.", details);
    }

    /**
     * The connection can fail before the answer starts or while it is being read. RestClient reports
     * these with different exceptions, but both have the I/O error as a cause. Without one, the answer
     * arrived completely and could not be understood.
     *
     * @param outOfTime whether the read timeout has passed. When it ends the reading of an answer, the
     *                  exception only says that the stream was closed.
     */
    private static SearchKnowledgeException fromFailedExchange(RestClientException exception, boolean outOfTime) {
        boolean connectionFailed = false;
        boolean timedOut = outOfTime;
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            connectionFailed |= cause instanceof IOException;
            timedOut |= cause instanceof HttpTimeoutException && !(cause instanceof HttpConnectTimeoutException);
        }
        if (!connectionFailed) {
            return unusableAnswer(exception);
        }
        return timedOut
                ? new SearchKnowledgeException(ErrorCode.UPSTREAM_TIMEOUT,
                        "DevDocs AI did not answer in time.", exception)
                : new SearchKnowledgeException(ErrorCode.UPSTREAM_UNAVAILABLE,
                        "DevDocs AI is not available.", exception);
    }

    private static SearchKnowledgeException unusableAnswer(Throwable cause) {
        return new SearchKnowledgeException(ErrorCode.UPSTREAM_ERROR,
                "DevDocs AI sent an unusable answer.", cause);
    }
}

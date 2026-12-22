package com.devdocs.mcp.tools.websearch;

import com.devdocs.mcp.common.ErrorCode;
import com.devdocs.mcp.common.ToolException;
import com.devdocs.mcp.common.UpstreamClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientResponseException;

/** Calls the <a href="https://docs.tavily.com/documentation/api-reference/endpoint/search">Tavily Search API</a>. */
@Component
class TavilyClient {

    private static final Logger log = LoggerFactory.getLogger(TavilyClient.class);

    record Response(List<Hit> results) {
    }

    record Hit(String title, String url, String content, Double score) {
    }

    private final UpstreamClient upstream;
    private final String apiKey;

    TavilyClient(WebSearchProperties properties) {
        this.upstream = new UpstreamClient("The web search provider",
                properties.baseUrl(), properties.connectTimeout(), properties.readTimeout());
        this.apiKey = properties.apiKey() == null ? "" : properties.apiKey().strip();
        // The HTTP client would reject such a key with an exception that contains it.
        if (!apiKey.matches("[\\x21-\\x7E]*")) {
            throw new IllegalStateException("TAVILY_API_KEY contains a space, a line break or another character "
                    + "that cannot be part of a key. Copy the key again.");
        }
        log.info("Web search uses Tavily {}", apiKey.isEmpty() ? "in keyless mode" : "with an API key");
    }

    List<Hit> search(String query, int maxResults) {
        Response response = upstream.call(
                client -> client.post()
                        .uri("/search")
                        .headers(this::authenticate)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        // A basic search costs one credit. One chunk per page keeps the snippets short.
                        .body(Map.of("query", query, "max_results", maxResults,
                                "search_depth", "basic", "chunks_per_source", 1))
                        .retrieve()
                        .body(Response.class),
                TavilyClient::knownFailure);
        if (response.results() == null) {
            throw upstream.unusableAnswer(null);
        }
        return response.results();
    }

    private void authenticate(HttpHeaders headers) {
        if (apiKey.isEmpty()) {
            headers.set("X-Tavily-Access-Mode", "keyless");
        } else {
            headers.setBearerAuth(apiKey);
        }
    }

    private static Optional<ToolException> knownFailure(RestClientResponseException exception) {
        return switch (exception.getStatusCode().value()) {
            case 401, 403 -> Optional.of(new ToolException(ErrorCode.UPSTREAM_ERROR,
                    "The web search provider rejected the server's API key.", exception));
            case 429 -> Optional.of(new ToolException(ErrorCode.RATE_LIMITED,
                    "The web search provider received too many requests.", retryAfter(exception), exception));
            // Tavily's own statuses for a used-up plan and pay-as-you-go budget.
            case 432, 433 -> Optional.of(new ToolException(ErrorCode.UPSTREAM_ERROR,
                    "The web search quota of this server is used up.", exception));
            default -> Optional.empty();
        };
    }

    private static Map<String, Object> retryAfter(RestClientResponseException exception) {
        HttpHeaders headers = exception.getResponseHeaders();
        String value = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
        return value != null && value.matches("\\d{1,6}")
                ? Map.of("retry_after_seconds", Integer.parseInt(value))
                : Map.of();
    }
}

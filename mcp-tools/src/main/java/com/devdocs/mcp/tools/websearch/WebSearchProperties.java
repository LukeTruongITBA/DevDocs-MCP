package com.devdocs.mcp.tools.websearch;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the {@code web_search} tool.
 *
 * @param apiKey            Tavily API key. Blank selects Tavily's free keyless mode
 * @param requestsPerMinute how many searches this server allows in any 60 seconds, over all clients
 */
@ConfigurationProperties("web-search")
public record WebSearchProperties(
        URI baseUrl, String apiKey, Duration connectTimeout, Duration readTimeout, int requestsPerMinute) {

    /** Leaves the API key out, so that it cannot end up in a log. */
    @Override
    public String toString() {
        return "WebSearchProperties[baseUrl=%s, connectTimeout=%s, readTimeout=%s, requestsPerMinute=%d]"
                .formatted(baseUrl, connectTimeout, readTimeout, requestsPerMinute);
    }
}

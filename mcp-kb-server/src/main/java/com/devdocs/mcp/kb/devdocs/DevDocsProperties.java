package com.devdocs.mcp.kb.devdocs;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the DevDocs AI gateway is and how long to wait for it. */
@ConfigurationProperties("devdocs")
public record DevDocsProperties(URI baseUrl, Duration connectTimeout, Duration readTimeout) {
}

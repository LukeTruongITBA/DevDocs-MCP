package com.devdocs.mcp.kb.devdocs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.devdocs.mcp.kb.search.ErrorCode;
import com.devdocs.mcp.kb.search.SearchKnowledgeException;
import com.devdocs.mcp.kb.search.SearchRequest;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class DevDocsClientTest {

    @Test
    void reportsUnavailableWhenNothingListens() throws IOException {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        DevDocsClient client = new DevDocsClient(
                new DevDocsProperties(URI.create("http://localhost:" + freePort),
                        Duration.ofSeconds(1), Duration.ofSeconds(1)),
                JsonMapper.shared());

        SearchKnowledgeException exception = catchThrowableOfType(SearchKnowledgeException.class,
                () -> client.retrieve(new SearchRequest("bean", SearchRequest.Filter.CURRENT_VERSIONS, 5)));

        assertThat(exception.code()).isEqualTo(ErrorCode.UPSTREAM_UNAVAILABLE);
        assertThat(exception.getMessage()).doesNotContain(String.valueOf(freePort));
    }
}

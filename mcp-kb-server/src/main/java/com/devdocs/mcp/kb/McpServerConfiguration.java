package com.devdocs.mcp.kb;

import com.devdocs.mcp.kb.devdocs.DevDocsProperties;
import com.devdocs.mcp.kb.search.SearchKnowledgeTool;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import java.util.List;
import org.springframework.ai.mcp.customizer.McpSyncServerCustomizer;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DevDocsProperties.class)
class McpServerConfiguration {

    @Bean
    List<SyncToolSpecification> toolSpecifications(SearchKnowledgeTool searchKnowledge) {
        return List.of(SyncToolSpecification.builder()
                .tool(searchKnowledge.definition())
                .callHandler((exchange, request) -> searchKnowledge.call(request))
                .build());
    }

    /**
     * The SDK's own validation answers with plain text. The tool validates against
     * the same schema and answers with a structured error instead.
     */
    @Bean
    McpSyncServerCustomizer toolValidatesItsOwnInput() {
        return server -> server.validateToolInputs(false);
    }
}

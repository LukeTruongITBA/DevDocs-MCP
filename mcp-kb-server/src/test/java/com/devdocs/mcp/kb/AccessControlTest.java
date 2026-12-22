package com.devdocs.mcp.kb;

import com.devdocs.mcp.common.AccessControlContract;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class AccessControlTest extends AccessControlContract {

    AccessControlTest() throws IOException {
        super("mcp-kb-server", "search_knowledge",
                new ClassPathResource("devdocs/retrieve-ok.json").getContentAsString(StandardCharsets.UTF_8));
    }

    @DynamicPropertySource
    static void useFakeDevDocs(DynamicPropertyRegistry registry) {
        registry.add("devdocs.base-url", UPSTREAM::url);
    }
}

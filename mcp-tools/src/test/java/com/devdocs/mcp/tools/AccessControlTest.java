package com.devdocs.mcp.tools;

import com.devdocs.mcp.common.AccessControlContract;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class AccessControlTest extends AccessControlContract {

    AccessControlTest() {
        super("mcp-tools", "web_search", "{\"results\":[]}");
    }

    @DynamicPropertySource
    static void useFakeTavily(DynamicPropertyRegistry registry) {
        registry.add("web-search.base-url", UPSTREAM::url);
    }
}

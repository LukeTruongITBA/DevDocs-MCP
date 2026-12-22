package com.devdocs.mcp.client.connection;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the client.
 *
 * @param servers        base URL of each server by its name. The MCP endpoint is {@code /mcp} below it
 * @param connectTimeout time allowed to open a network connection
 * @param requestTimeout time allowed for a handshake and for a check
 * @param checkInterval  pause between two checks of a server, and between two attempts to reconnect
 */
@ConfigurationProperties("mcp-client")
record McpClientProperties(
        Map<String, URI> servers, Duration connectTimeout, Duration requestTimeout, Duration checkInterval) {
}

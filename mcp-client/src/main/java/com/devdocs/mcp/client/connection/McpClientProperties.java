package com.devdocs.mcp.client.connection;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the client.
 *
 * @param servers        the servers to connect to, by name. The name is also the audience of their tokens
 * @param token          where and how to get access tokens
 * @param connectTimeout time allowed to open a network connection
 * @param requestTimeout time allowed for a handshake, for a check and for getting a token
 * @param checkInterval  pause between two checks of a server, and between two attempts to reconnect
 */
@ConfigurationProperties("mcp-client")
record McpClientProperties(
        Map<String, Server> servers,
        Token token,
        Duration connectTimeout,
        Duration requestTimeout,
        Duration checkInterval) {

    /** Refuses a wrong setting at startup. Otherwise every check would fail, and leave an HTTP client open. */
    McpClientProperties {
        servers.forEach((name, server) -> {
            if (server.url() == null || server.url().getHost() == null) {
                throw new IllegalStateException("The URL of the server " + name
                        + " is missing or incomplete. Example: http://localhost:8090");
            }
        });
    }

    /**
     * @param url    base URL. The MCP endpoint is {@code /mcp} below it
     * @param scopes the tools that the client may call there, as {@code tools:<name>}
     */
    record Server(URI url, Set<String> scopes) {
    }

    record Token(URI url, String clientId, String clientSecret) {

        Token {
            if (clientSecret == null || clientSecret.isBlank()) {
                throw new IllegalStateException("MCP_CLIENT_SECRET is not set. scripts/init-env.mjs creates one.");
            }
        }

        /** Without the secret, so that it cannot reach a log. */
        @Override
        public String toString() {
            return "Token[url=" + url + ", clientId=" + clientId + "]";
        }
    }
}

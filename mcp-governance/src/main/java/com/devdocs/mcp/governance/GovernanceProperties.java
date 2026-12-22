package com.devdocs.mcp.governance;

import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the token service.
 *
 * @param clientSecret password of mcp-client
 * @param servers      names of the MCP servers that a token can be issued for
 */
@ConfigurationProperties("governance")
record GovernanceProperties(String clientSecret, Set<String> servers) {

    private static final int SHORTEST_SECRET = 32;

    GovernanceProperties {
        if (clientSecret == null || clientSecret.strip().length() < SHORTEST_SECRET) {
            throw new IllegalStateException("MCP_CLIENT_SECRET must have at least " + SHORTEST_SECRET
                    + " characters. scripts/init-env.mjs creates one.");
        }
    }

    /** Without the secret, so that it cannot reach a log. */
    @Override
    public String toString() {
        return "GovernanceProperties[servers=" + servers + "]";
    }
}

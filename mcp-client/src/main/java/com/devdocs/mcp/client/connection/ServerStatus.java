package com.devdocs.mcp.client.connection;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import java.time.Instant;
import tools.jackson.databind.PropertyNamingStrategies.SnakeCaseStrategy;
import tools.jackson.databind.annotation.JsonNaming;

/**
 * What is known about one configured server.
 *
 * @param since           start of the current session, or of the current outage
 * @param protocolVersion negotiated in the handshake. Only while connected, like server and capabilities
 * @param problem         why the server is unavailable
 */
@JsonNaming(SnakeCaseStrategy.class)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ServerStatus(
        String name,
        State state,
        Instant since,
        Instant checkedAt,
        String protocolVersion,
        Server server,
        ServerCapabilities capabilities,
        String problem) {

    public enum State {
        /** Not checked yet. */
        CONNECTING,
        CONNECTED,
        /** The last check failed. The client keeps trying. */
        UNAVAILABLE
    }

    /** How the server names itself. */
    public record Server(String name, String version) {
    }
}

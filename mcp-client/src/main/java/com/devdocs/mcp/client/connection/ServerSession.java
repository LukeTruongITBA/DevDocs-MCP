package com.devdocs.mcp.client.connection;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema.Implementation;
import io.modelcontextprotocol.spec.McpSchema.InitializeResult;
import java.net.URI;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One MCP session with a server, from the handshake until it is closed. */
class ServerSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ServerSession.class);
    private static final Implementation CLIENT_INFO =
            Implementation.builder("devdocs-mcp-client", "0.0.1").build();

    private final McpClientTransport transport;
    private final McpSyncClient client;

    private ServerSession(McpClientTransport transport, Duration requestTimeout) {
        this.transport = transport;
        this.client = McpClient.sync(transport)
                .clientInfo(CLIENT_INFO)
                .initializationTimeout(requestTimeout)
                .requestTimeout(requestTimeout)
                .build();
    }

    /** Connects and negotiates the protocol version and the capabilities. */
    static ServerSession open(URI serverUrl, Duration connectTimeout, Duration requestTimeout) {
        ServerSession session = new ServerSession(
                HttpClientStreamableHttpTransport.builder(serverUrl.toString()).connectTimeout(connectTimeout).build(),
                requestTimeout);
        try {
            session.client.initialize();
            return session;
        } catch (RuntimeException exception) {
            session.close();
            throw exception;
        }
    }

    /** Asks the server for a sign of life and returns what was negotiated. */
    InitializeResult ping() {
        client.ping();
        InitializeResult result = client.getCurrentInitializationResult();
        if (result == null) {
            throw new IllegalStateException("The session ended during the check");
        }
        return result;
    }

    /** Never throws, so that an old session cannot get in the way of a new one. */
    @Override
    public void close() {
        try {
            client.close();
        } catch (RuntimeException exception) {
            // The SDK client can fail here while it repairs a lost session in the background,
            // and then leaves the transport open.
            log.debug("The client did not close cleanly", exception);
            transport.close();
        }
    }
}

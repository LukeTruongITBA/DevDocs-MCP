package com.devdocs.mcp.client.connection;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema.Implementation;
import io.modelcontextprotocol.spec.McpSchema.InitializeResult;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One MCP session with a server, from the handshake until it is closed. */
class ServerSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ServerSession.class);
    private static final Implementation CLIENT_INFO =
            Implementation.builder("devdocs-mcp-client", "0.0.1").build();

    private final HttpClient httpClient;
    private final Duration requestTimeout;
    private final McpClientTransport transport;
    private final McpSyncClient client;

    private ServerSession(URI serverUrl, HttpClient httpClient, Duration requestTimeout) {
        // The SDK would replace the path of the server URL with "/mcp".
        String endpoint = serverUrl.toString().replaceFirst("/+$", "") + "/mcp";
        this.httpClient = httpClient;
        this.requestTimeout = requestTimeout;
        this.transport = HttpClientStreamableHttpTransport.builder(serverUrl.toString())
                .endpoint(endpoint)
                .clientBuilder(new FixedHttpClient(httpClient))
                .build();
        this.client = McpClient.sync(transport)
                .clientInfo(CLIENT_INFO)
                .initializationTimeout(requestTimeout)
                .requestTimeout(requestTimeout)
                .build();
    }

    /** Connects and negotiates the protocol version and the capabilities. */
    static ServerSession open(URI serverUrl, Duration connectTimeout, Duration requestTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build();
        ServerSession session = new ServerSession(serverUrl, httpClient, requestTimeout);
        try {
            session.client.initialize();
            return session;
        } catch (RuntimeException | Error exception) {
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
        // Without this, the threads of the HTTP client stay until a garbage collection. The request that
        // ends the session on the server may still finish, but not wait for a server that hangs.
        httpClient.shutdown();
        CompletableFuture.delayedExecutor(requestTimeout.toMillis(), TimeUnit.MILLISECONDS)
                .execute(httpClient::shutdownNow);
    }
}

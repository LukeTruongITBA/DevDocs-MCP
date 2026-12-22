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
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One MCP session with a server, from the handshake until it is closed. */
class ServerSession implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ServerSession.class);
    private static final Implementation CLIENT_INFO =
            Implementation.builder("devdocs-mcp-client", "0.0.1").build();
    /** How long before its end a token is replaced. */
    private static final Duration RENEWAL_MARGIN = Duration.ofMinutes(1);

    private final HttpClient httpClient;
    private final Duration requestTimeout;
    private final Supplier<AccessToken> tokens;
    private final McpClientTransport transport;
    private final McpSyncClient client;
    private volatile AccessToken token;

    private ServerSession(
            URI serverUrl,
            Supplier<AccessToken> tokens,
            AccessToken token,
            HttpClient httpClient,
            Duration requestTimeout) {
        this.tokens = tokens;
        this.token = token;
        // The SDK would replace the path of the server URL with "/mcp".
        String endpoint = serverUrl.toString().replaceFirst("/+$", "") + "/mcp";
        this.httpClient = httpClient;
        this.requestTimeout = requestTimeout;
        this.transport = HttpClientStreamableHttpTransport.builder(serverUrl.toString())
                .endpoint(endpoint)
                .clientBuilder(new FixedHttpClient(httpClient))
                .httpRequestCustomizer((request, method, uri, body, context) ->
                        request.setHeader("Authorization", "Bearer " + this.token.value()))
                .build();
        this.client = McpClient.sync(transport)
                .clientInfo(CLIENT_INFO)
                .initializationTimeout(requestTimeout)
                .requestTimeout(requestTimeout)
                .build();
    }

    /**
     * Connects and negotiates the protocol version and the capabilities.
     *
     * @param tokens gets a new access token for this server
     */
    static ServerSession open(
            URI serverUrl, Supplier<AccessToken> tokens, Duration connectTimeout, Duration requestTimeout) {
        // First, because nobody would shut down the HTTP client if there is no token.
        AccessToken token = tokens.get();
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(connectTimeout)
                .build();
        ServerSession session = new ServerSession(serverUrl, tokens, token, httpClient, requestTimeout);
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
        renewToken();
        client.ping();
        InitializeResult result = client.getCurrentInitializationResult();
        if (result == null) {
            throw new IllegalStateException("The session ended during the check");
        }
        return result;
    }

    /** The current token is used as long as it is valid, so a short outage of mcp-governance has no effect. */
    private void renewToken() {
        if (!token.expiresWithin(RENEWAL_MARGIN)) {
            return;
        }
        try {
            token = tokens.get();
        } catch (TokenException exception) {
            if (token.expiresWithin(Duration.ZERO)) {
                throw exception;
            }
            log.debug("Keeping the current access token", exception);
        }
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

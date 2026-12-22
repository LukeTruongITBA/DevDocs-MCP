package com.devdocs.mcp.client.connection;

import com.devdocs.mcp.client.connection.ServerStatus.Server;
import com.devdocs.mcp.client.connection.ServerStatus.State;
import io.modelcontextprotocol.client.transport.McpHttpClientTransportAuthorizationException;
import io.modelcontextprotocol.spec.McpSchema.InitializeResult;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The connection to one server. {@link #check()} opens it, notices when it is lost and opens it again. */
class ServerConnection {

    private static final Logger log = LoggerFactory.getLogger(ServerConnection.class);

    private final String name;
    private final Supplier<ServerSession> sessions;
    private ServerSession session;
    private InitializeResult negotiated;
    private volatile ServerStatus status;

    /** @param sessions opens a new session with this server */
    ServerConnection(String name, Supplier<ServerSession> sessions) {
        this.name = name;
        this.sessions = sessions;
        Instant now = Instant.now();
        this.status = new ServerStatus(name, State.CONNECTING, now, null, null, null, null, null);
    }

    ServerStatus status() {
        return status;
    }

    /**
     * Never throws, not even an {@link Error}: the scheduler would silently stop checking this server.
     * A failure is logged when it starts, not on every further attempt.
     */
    synchronized void check() {
        try {
            connected(handshakeOrPing());
        } catch (RuntimeException | Error exception) {
            unavailable(exception);
        }
    }

    private InitializeResult handshakeOrPing() {
        if (session != null) {
            try {
                return session.ping();
            } catch (RuntimeException exception) {
                // The server may have restarted and forgotten the session, so try a new one at once.
                log.debug("Lost the session with {}", name, exception);
                close();
            }
        }
        // Always a new client. The SDK client also repairs a lost session by itself, but in the
        // background, where it can disturb a check that runs at the same time.
        session = sessions.get();
        return session.ping();
    }

    synchronized void close() {
        if (session != null) {
            session.close();
            session = null;
        }
    }

    private void connected(InitializeResult result) {
        Instant now = Instant.now();
        boolean newSession = result != negotiated || status.state() != State.CONNECTED;
        if (newSession) {
            log.info("Connected to {}: server={} {}, protocol={}, capabilities={}", name,
                    result.serverInfo().name(), result.serverInfo().version(),
                    result.protocolVersion(), result.capabilities());
        }
        Instant since = newSession ? now : status.since();
        negotiated = result;
        status = new ServerStatus(name, State.CONNECTED, since, now, result.protocolVersion(),
                new Server(result.serverInfo().name(), result.serverInfo().version()), result.capabilities(), null);
    }

    private void unavailable(Throwable exception) {
        Instant now = Instant.now();
        boolean sameOutage = status.state() == State.UNAVAILABLE;
        String problem = describe(exception);
        status = new ServerStatus(name, State.UNAVAILABLE, sameOutage ? status.since() : now, now,
                null, null, null, problem);
        if (!sameOutage) {
            log.warn("{} is unavailable, will keep trying: {} cause={}", name, problem, rootCause(exception).toString());
        }
    }

    private static String describe(Throwable exception) {
        if (exception instanceof Error) {
            return "The check failed inside mcp-client.";
        }
        if (exception instanceof TokenException) {
            return exception.getMessage();
        }
        if (hasCause(exception, McpHttpClientTransportAuthorizationException.class)) {
            return "The server refused the access token.";
        }
        if (hasCause(exception, ConnectException.class)) {
            return "The server cannot be reached.";
        }
        if (hasCause(exception, HttpTimeoutException.class)
                || hasCause(exception, TimeoutException.class)) {
            return "The server did not answer in time.";
        }
        return "The server did not complete the MCP handshake or check.";
    }

    private static boolean hasCause(Throwable exception, Class<? extends Throwable> type) {
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    private static Throwable rootCause(Throwable exception) {
        Throwable cause = exception;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }
}

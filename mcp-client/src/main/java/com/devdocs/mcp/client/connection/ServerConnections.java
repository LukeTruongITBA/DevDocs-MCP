package com.devdocs.mcp.client.connection;

import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Keeps a connection to every configured server. Each has its own thread, so a slow one delays no other. */
@Component
@EnableConfigurationProperties(McpClientProperties.class)
public class ServerConnections {

    private final List<ServerConnection> connections;
    private final long checkIntervalMillis;
    private final ScheduledExecutorService scheduler;

    ServerConnections(McpClientProperties properties) {
        TokenClient tokens = new TokenClient(properties);
        this.connections = properties.servers().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(server -> new ServerConnection(server.getKey(), () -> ServerSession.open(
                        server.getValue().url(),
                        () -> tokens.fetch(server.getKey(), server.getValue().scopes()),
                        properties.connectTimeout(), properties.requestTimeout())))
                .toList();
        this.checkIntervalMillis = properties.checkInterval().toMillis();
        this.scheduler = Executors.newScheduledThreadPool(
                Math.max(1, connections.size()), Thread.ofPlatform().daemon().name("mcp-connection-", 1).factory());
    }

    /** Runs after startup, so the application starts even when no server answers. */
    @EventListener(ApplicationReadyEvent.class)
    void start() {
        for (ServerConnection connection : connections) {
            scheduler.scheduleWithFixedDelay(connection::check, 0, checkIntervalMillis, TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
        connections.forEach(ServerConnection::close);
    }

    /** The status of every configured server, ordered by name. */
    public List<ServerStatus> statuses() {
        return connections.stream().map(ServerConnection::status).toList();
    }
}

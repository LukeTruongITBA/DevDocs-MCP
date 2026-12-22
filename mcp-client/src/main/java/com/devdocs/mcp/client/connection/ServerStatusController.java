package com.devdocs.mcp.client.connection;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ServerStatusController {

    private final ServerConnections connections;

    ServerStatusController(ServerConnections connections) {
        this.connections = connections;
    }

    @GetMapping("/api/servers")
    List<ServerStatus> servers() {
        return connections.statuses();
    }
}

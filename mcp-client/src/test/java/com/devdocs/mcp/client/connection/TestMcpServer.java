package com.devdocs.mcp.client.connection;

import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.HttpServletStreamableServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import org.apache.catalina.Context;
import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;

/** A real MCP server on a fixed port, so that a test can stop it and start it again. */
class TestMcpServer implements AutoCloseable {

    private final Tomcat tomcat = new Tomcat();
    private final McpSyncServer server;

    TestMcpServer(int port, String name, String version, ServerCapabilities capabilities) {
        HttpServletStreamableServerTransportProvider transport =
                HttpServletStreamableServerTransportProvider.builder().mcpEndpoint("/mcp").build();
        server = McpServer.sync(transport).serverInfo(name, version).capabilities(capabilities).build();
        try {
            tomcat.setBaseDir(Files.createTempDirectory("test-mcp-server").toString());
            tomcat.setPort(port);
            Context context = tomcat.addContext("", null);
            Tomcat.addServlet(context, "mcp", transport).setAsyncSupported(true);
            context.addServletMappingDecoded("/*", "mcp");
            tomcat.getConnector().setProperty("address", "127.0.0.1");
            tomcat.start();
        } catch (IOException | LifecycleException exception) {
            throw new IllegalStateException(exception);
        }
    }

    static ServerCapabilities tools() {
        return ServerCapabilities.builder().tools(true).build();
    }

    static int freePort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }

    @Override
    public void close() {
        try {
            server.close();
            tomcat.stop();
            tomcat.destroy();
        } catch (LifecycleException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

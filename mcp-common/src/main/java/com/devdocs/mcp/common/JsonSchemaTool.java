package com.devdocs.mcp.common;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A tool whose arguments are described by a JSON schema file. It checks that the caller may use the
 * tool (scope {@code tools:<name>}), validates the arguments, runs the tool, logs the call and builds the result. Failures are returned as tool results with
 * {@code isError=true}, as MCP recommends, so the calling model can read and correct them.
 *
 * <p>Servers must switch off the MCP SDK's own input validation, which answers with plain text
 * before the tool is reached.
 */
public abstract class JsonSchemaTool {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private final Logger log = LoggerFactory.getLogger(getClass());
    private final JsonMapper jsonMapper;
    private final ArgumentsValidator validator;
    private final Tool definition;
    private final String requiredScope;

    /**
     * What a successful call produced.
     *
     * @param payload    sent to the client as JSON
     * @param logSummary facts for the log, without user input
     */
    public record Output(Object payload, String logSummary) {
    }

    /** Reads the schema from {@code tools/<name>.schema.json} on the class path. */
    protected JsonSchemaTool(
            String name, String title, String description, ToolAnnotations annotations, JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
        this.requiredScope = "tools:" + name;
        JsonNode schema = readSchema("tools/" + name + ".schema.json", jsonMapper);
        this.validator = new ArgumentsValidator(schema, jsonMapper);
        this.definition = new Tool.Builder()
                .name(name)
                .title(title)
                .description(description)
                .inputSchema(jsonMapper.convertValue(schema, MAP))
                .annotations(annotations)
                .build();
    }

    /** Runs the tool with arguments that match its schema. Expected failures are {@link ToolException}s. */
    protected abstract Output run(JsonNode arguments);

    public final SyncToolSpecification specification() {
        return SyncToolSpecification.builder()
                .tool(definition)
                .callHandler((exchange, request) -> call(request))
                .build();
    }

    private CallToolResult call(CallToolRequest request) {
        long start = System.nanoTime();
        String name = definition.name();
        try {
            checkScope();
            Output output = run(validator.validate(request.arguments()));
            CallToolResult result = toResult(output.payload(), false);
            log.info("{} ok: {}, durationMs={}", name, output.logSummary(), elapsedMs(start));
            return result;
        } catch (ToolException exception) {
            log.warn("{} failed: code={}, message={}, durationMs={}, cause={}",
                    name, exception.code(), exception.getMessage(), elapsedMs(start),
                    describeForLog(exception.getCause()));
            return failure(exception.code(), exception.getMessage(), exception.details());
        } catch (RuntimeException exception) {
            log.error("{} failed: code={}, durationMs={}",
                    name, ErrorCode.INTERNAL_ERROR, elapsedMs(start), exception);
            return failure(ErrorCode.INTERNAL_ERROR, "The tool failed unexpectedly.", Map.of());
        }
    }

    /** Without a caller, the call is denied too. */
    private void checkScope() {
        Authentication caller = SecurityContextHolder.getContext().getAuthentication();
        boolean allowed = caller != null && caller.isAuthenticated() && caller.getAuthorities().stream()
                .anyMatch(authority -> ("SCOPE_" + requiredScope).equals(authority.getAuthority()));
        if (!allowed) {
            throw new ToolException(ErrorCode.FORBIDDEN, "The access token does not allow this tool.",
                    Map.of("required_scope", requiredScope));
        }
    }

    private CallToolResult failure(ErrorCode code, String message, Map<String, Object> details) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code.name());
        error.put("message", message);
        error.put("retryable", code.retryable());
        if (!details.isEmpty()) {
            error.put("details", details);
        }
        return toResult(Map.of("error", error), true);
    }

    /** The JSON is also sent as text for clients that do not read structured content. */
    private CallToolResult toResult(Object payload, boolean isError) {
        Map<String, Object> structured = jsonMapper.convertValue(payload, MAP);
        return CallToolResult.builder()
                .structuredContent(structured)
                .addTextContent(jsonMapper.writeValueAsString(structured))
                .isError(isError)
                .build();
    }

    private static JsonNode readSchema(String path, JsonMapper jsonMapper) {
        try (InputStream input = new ClassPathResource(path).getInputStream()) {
            return jsonMapper.readTree(input);
        } catch (IOException exception) {
            throw new UncheckedIOException("Cannot read the tool schema " + path, exception);
        }
    }

    /** An error answer is logged by status only, because its body can repeat the query or carry foreign text. */
    private static String describeForLog(Throwable cause) {
        if (cause == null) {
            return "none";
        }
        return cause instanceof RestClientResponseException response
                ? "HTTP status " + response.getStatusCode().value()
                : cause.toString();
    }

    private static long elapsedMs(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }
}

package com.devdocs.mcp.common;

import java.util.Map;

/**
 * A failure that is reported to the MCP client. The message and details must be
 * safe to show: no internal addresses, stack traces, secrets or raw upstream bodies.
 */
public class ToolException extends RuntimeException {

    private final ErrorCode code;
    private final transient Map<String, Object> details;

    public ToolException(ErrorCode code, String message, Map<String, Object> details, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.details = details;
    }

    public ToolException(ErrorCode code, String message, Map<String, Object> details) {
        this(code, message, details, null);
    }

    public ToolException(ErrorCode code, String message, Throwable cause) {
        this(code, message, Map.of(), cause);
    }

    public ErrorCode code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }
}

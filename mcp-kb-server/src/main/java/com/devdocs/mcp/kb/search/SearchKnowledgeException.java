package com.devdocs.mcp.kb.search;

import java.util.Map;

/**
 * A failure that is reported to the MCP client. The message and details must be
 * safe to show: no internal addresses, stack traces or raw upstream bodies.
 */
public class SearchKnowledgeException extends RuntimeException {

    private final ErrorCode code;
    private final transient Map<String, Object> details;

    public SearchKnowledgeException(ErrorCode code, String message, Map<String, Object> details) {
        super(message);
        this.code = code;
        this.details = details;
    }

    public SearchKnowledgeException(ErrorCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.details = Map.of();
    }

    public ErrorCode code() {
        return code;
    }

    public Map<String, Object> details() {
        return details;
    }
}

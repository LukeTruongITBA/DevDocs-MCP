package com.devdocs.mcp.kb.search;

/** Error codes returned to MCP clients. They are part of the tool contract. */
public enum ErrorCode {

    /** The arguments do not match the tool's JSON schema. */
    INVALID_INPUT(false),
    /** The arguments match the schema, but DevDocs AI rejected the filter. */
    INVALID_FILTER(false),
    /** DevDocs AI did not answer in time. */
    UPSTREAM_TIMEOUT(true),
    /** DevDocs AI could not be reached. */
    UPSTREAM_UNAVAILABLE(true),
    /** DevDocs AI failed or sent an unusable answer. */
    UPSTREAM_ERROR(false),
    /** Unexpected failure in this server. */
    INTERNAL_ERROR(false);

    private final boolean retryable;

    ErrorCode(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}

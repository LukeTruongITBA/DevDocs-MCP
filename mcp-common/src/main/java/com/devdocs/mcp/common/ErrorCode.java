package com.devdocs.mcp.common;

/** Error codes returned to MCP clients. They are part of the contract of every tool. */
public enum ErrorCode {

    /** The access token does not include the scope of the tool. */
    FORBIDDEN(false),
    /** The arguments do not match the tool's JSON schema. */
    INVALID_INPUT(false),
    /** The arguments match the schema, but the search filter is not usable. */
    INVALID_FILTER(false),
    /** Too many calls. */
    RATE_LIMITED(true),
    /** The service behind the tool did not answer in time. */
    UPSTREAM_TIMEOUT(true),
    /** The service behind the tool could not be reached. */
    UPSTREAM_UNAVAILABLE(true),
    /** The service behind the tool failed or sent an unusable answer. */
    UPSTREAM_ERROR(false),
    /** Unexpected failure in the MCP server itself. */
    INTERNAL_ERROR(false);

    private final boolean retryable;

    ErrorCode(boolean retryable) {
        this.retryable = retryable;
    }

    public boolean retryable() {
        return retryable;
    }
}

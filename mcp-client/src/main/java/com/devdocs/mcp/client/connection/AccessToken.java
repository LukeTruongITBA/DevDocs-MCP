package com.devdocs.mcp.client.connection;

import java.time.Duration;
import java.time.Instant;

/** A token that lets the client use one server until it expires. */
record AccessToken(String value, Instant expiresAt) {

    boolean expiresWithin(Duration duration) {
        return !Instant.now().plus(duration).isBefore(expiresAt);
    }

    /** Without the token, so that it cannot reach a log. */
    @Override
    public String toString() {
        return "AccessToken[expiresAt=" + expiresAt + "]";
    }
}

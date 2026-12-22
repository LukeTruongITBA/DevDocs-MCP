package com.devdocs.mcp.client.connection;

/** The client could not get an access token. The message is shown in the status of the server. */
class TokenException extends RuntimeException {

    TokenException(String message, Throwable cause) {
        super(message, cause);
    }
}

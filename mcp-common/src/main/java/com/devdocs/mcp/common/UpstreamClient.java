package com.devdocs.mcp.common;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Calls the HTTP service behind a tool and turns every failure into a {@link ToolException}. */
public class UpstreamClient {

    private final String serviceName;
    private final Duration readTimeout;
    private final RestClient restClient;

    /** @param serviceName how error messages name the service, for example "DevDocs AI" */
    public UpstreamClient(String serviceName, URI baseUrl, Duration connectTimeout, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        this.serviceName = serviceName;
        this.readTimeout = readTimeout;
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    /**
     * @param request      sends the request and reads the answer
     * @param knownFailure explains error statuses that have a special meaning for this service
     */
    public <T> T call(
            Function<RestClient, T> request,
            Function<RestClientResponseException, Optional<ToolException>> knownFailure) {
        long start = System.nanoTime();
        T answer;
        try {
            answer = request.apply(restClient);
        } catch (RestClientResponseException exception) {
            throw knownFailure.apply(exception).orElseGet(() -> fromStatus(exception));
        } catch (RestClientException exception) {
            boolean outOfTime = System.nanoTime() - start >= readTimeout.toNanos();
            throw fromFailedExchange(exception, outOfTime);
        }
        if (answer == null) {
            throw unusableAnswer(null);
        }
        return answer;
    }

    public ToolException unusableAnswer(Throwable cause) {
        return new ToolException(ErrorCode.UPSTREAM_ERROR, serviceName + " sent an unusable answer.", cause);
    }

    private ToolException fromStatus(RestClientResponseException exception) {
        int status = exception.getStatusCode().value();
        return switch (status) {
            case 502, 503 -> unavailable(exception);
            case 504 -> timeout(exception);
            default -> new ToolException(ErrorCode.UPSTREAM_ERROR,
                    serviceName + " failed with HTTP status " + status + ".", exception);
        };
    }

    /**
     * The connection can fail before the answer starts or while it is being read. RestClient reports
     * these with different exceptions, but both have the I/O error as a cause. Without one, the answer
     * arrived completely and could not be understood.
     *
     * @param outOfTime whether the read timeout has passed. When it ends the reading of an answer, the
     *                  exception only says that the stream was closed.
     */
    private ToolException fromFailedExchange(RestClientException exception, boolean outOfTime) {
        boolean connectionFailed = false;
        boolean timedOut = outOfTime;
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            connectionFailed |= cause instanceof IOException;
            timedOut |= cause instanceof HttpTimeoutException && !(cause instanceof HttpConnectTimeoutException);
        }
        if (!connectionFailed) {
            return unusableAnswer(exception);
        }
        return timedOut ? timeout(exception) : unavailable(exception);
    }

    private ToolException timeout(Throwable cause) {
        return new ToolException(ErrorCode.UPSTREAM_TIMEOUT, serviceName + " did not answer in time.", cause);
    }

    private ToolException unavailable(Throwable cause) {
        return new ToolException(ErrorCode.UPSTREAM_UNAVAILABLE, serviceName + " is not available.", cause);
    }
}

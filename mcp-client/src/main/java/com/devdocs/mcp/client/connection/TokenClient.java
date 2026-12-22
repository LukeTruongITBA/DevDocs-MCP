package com.devdocs.mcp.client.connection;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Set;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Gets access tokens from mcp-governance (OAuth 2.0 client credentials). */
class TokenClient {

    private record Answer(
            @JsonProperty("access_token") String accessToken, @JsonProperty("expires_in") long expiresIn) {
    }

    private final RestClient restClient;

    TokenClient(McpClientProperties properties) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build());
        requestFactory.setReadTimeout(properties.requestTimeout());
        McpClientProperties.Token token = properties.token();
        this.restClient = RestClient.builder()
                .baseUrl(token.url())
                .defaultHeaders(headers -> headers.setBasicAuth(
                        encode(token.clientId()), encode(token.clientSecret())))
                .requestFactory(requestFactory)
                .build();
    }

    /** OAuth 2.0 requires this for the credentials in the header (RFC 6749, section 2.3.1). */
    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * @param server the only server that will accept the token
     * @param scopes the tools that the token allows
     */
    AccessToken fetch(String server, Set<String> scopes) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("resource", server);
        form.add("scope", String.join(" ", scopes));
        Answer answer;
        try {
            answer = restClient.post()
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Answer.class);
        } catch (RestClientResponseException exception) {
            throw new TokenException("mcp-governance refused to issue an access token (HTTP status "
                    + exception.getStatusCode().value() + ").", exception);
        } catch (ResourceAccessException exception) {
            throw new TokenException("No access token: mcp-governance did not answer.", exception);
        } catch (RestClientException exception) {
            throw unusableAnswer(exception);
        }
        if (answer == null || answer.accessToken() == null) {
            throw unusableAnswer(null);
        }
        return new AccessToken(answer.accessToken(), Instant.now().plusSeconds(answer.expiresIn()));
    }

    private static TokenException unusableAnswer(Throwable cause) {
        return new TokenException("No access token: mcp-governance sent an unusable answer.", cause);
    }
}

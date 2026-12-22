package com.devdocs.mcp.governance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jwt.SignedJWT;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "MCP_CLIENT_SECRET=" + McpGovernanceApplicationTest.SECRET)
@ExtendWith(OutputCaptureExtension.class)
class McpGovernanceApplicationTest {

    /** With characters that have a meaning in URL encoding, as in a Base64 secret. */
    static final String SECRET = "test-secret+that/is%41not-used-anywhere-else=";
    private static final String TOKEN_FOR_TOOLS = "grant_type=client_credentials&resource=mcp-tools";

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void healthEndpointReportsUp() throws Exception {
        HttpResponse<String> response = get("/actuator/health");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
    }

    @Test
    void issuesSignedTokenForOneServerWithTheRequestedScopeOnly(CapturedOutput output) throws Exception {
        HttpResponse<String> response = requestToken(TOKEN_FOR_TOOLS + "&scope=tools:web_search", SECRET);

        assertThat(response.statusCode()).isEqualTo(200);
        String token = jsonMapper.readTree(response.body()).path("access_token").asString();
        SignedJWT jwt = SignedJWT.parse(token);
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo("http://localhost:8093");
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo("mcp-client");
        assertThat(jwt.getJWTClaimsSet().getAudience()).containsExactly("mcp-tools");
        assertThat(jwt.getJWTClaimsSet().getStringListClaim("scope")).containsExactly("tools:web_search");
        assertThat(jwt.getJWTClaimsSet().getExpirationTime().toInstant())
                .isBetween(Instant.now().plus(Duration.ofMinutes(4)), Instant.now().plus(Duration.ofMinutes(5)));

        JWKSet keys = JWKSet.parse(get("/oauth2/jwks").body());
        assertThat(keys.getKeys()).noneMatch(key -> key.isPrivate());
        assertThat(jwt.verify(new RSASSAVerifier(
                keys.getKeyByKeyId(jwt.getHeader().getKeyID()).toRSAKey()))).isTrue();

        assertThat(output.getAll()).contains("Token issued: client=mcp-client, server=mcp-tools")
                .doesNotContain(token).doesNotContain(SECRET);
    }

    @Test
    void givesNoScopeThatWasNotAskedFor() throws Exception {
        HttpResponse<String> response = requestToken(TOKEN_FOR_TOOLS, SECRET);

        JsonNode json = jsonMapper.readTree(response.body());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(json.has("scope")).isFalse();
        assertThat(SignedJWT.parse(json.path("access_token").asString()).getJWTClaimsSet().getClaims())
                .doesNotContainKey("scope");
    }

    @ParameterizedTest
    @CsvSource({
            "grant_type=client_credentials&resource=mcp-tools&scope=tools:delete_everything, invalid_scope",
            "grant_type=client_credentials&scope=tools:web_search, invalid_target",
            "grant_type=client_credentials&resource=other&scope=tools:web_search, invalid_target",
            "grant_type=client_credentials&resource=mcp-tools&resource=mcp-kb-server, invalid_target"})
    void refusesUnknownScopesAndServers(String form, String error, CapturedOutput output) throws Exception {
        HttpResponse<String> response = requestToken(form, SECRET);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(jsonMapper.readTree(response.body()).path("error").asString()).isEqualTo(error);
        assertThat(output.getAll()).contains("Token refused: reason=" + error);
    }

    @Test
    void refusesWrongSecret(CapturedOutput output) throws Exception {
        HttpResponse<String> response = requestToken(TOKEN_FOR_TOOLS, "wrong");

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("invalid_client").doesNotContain("access_token");
        assertThat(output.getAll()).contains("Token refused: reason=invalid_client");
    }

    @Test
    void offersNothingElse() throws Exception {
        assertThat(get("/actuator/env").statusCode()).isBetween(401, 404);
        assertThat(get("/login").statusCode()).isBetween(401, 404);
    }

    /** Nothing remembers the issued tokens, so an answer would be wrong: "revoked" tokens would keep working. */
    @ParameterizedTest
    @ValueSource(strings = {"/oauth2/revoke", "/oauth2/introspect"})
    void doesNotPretendToRevokeOrLookUpTokens(String path) throws Exception {
        String token = jsonMapper.readTree(requestToken(TOKEN_FOR_TOOLS, SECRET).body()).path("access_token").asString();

        assertThat(post(path, "token=" + token, SECRET).statusCode()).isBetween(401, 404);
    }

    /** Tokens travel over plain HTTP, so other machines must not reach the service. */
    @Test
    void listensOnLoopbackOnly() throws Exception {
        List<Inet4Address> externalAddresses = NetworkInterface.networkInterfaces()
                .flatMap(NetworkInterface::inetAddresses)
                .filter(address -> !address.isLoopbackAddress())
                .filter(Inet4Address.class::isInstance)
                .map(Inet4Address.class::cast)
                .toList();
        assumeThat(externalAddresses).isNotEmpty();

        assertThat(externalAddresses).allSatisfy(address -> {
            try (Socket socket = new Socket()) {
                assertThatThrownBy(() -> socket.connect(new InetSocketAddress(address, port), 1000))
                        .isInstanceOf(IOException.class);
            }
        });
    }

    @ParameterizedTest
    @CsvSource({"''", "short", "'                                        '"})
    void doesNotStartWithWeakSecret(String secret) {
        assertThatIllegalStateException()
                .isThrownBy(() -> new GovernanceProperties(secret, Set.of("mcp-tools")))
                .withMessageContaining("MCP_CLIENT_SECRET");
        assertThat(new GovernanceProperties(SECRET, Set.of()).toString()).doesNotContain(SECRET);
    }

    private HttpResponse<String> requestToken(String form, String secret) throws Exception {
        return post("/oauth2/token", form, secret);
    }

    private HttpResponse<String> post(String path, String form, String secret) throws Exception {
        String credentials = Base64.getEncoder()
                .encodeToString(("mcp-client:" + URLEncoder.encode(secret, StandardCharsets.UTF_8))
                        .getBytes(StandardCharsets.UTF_8));
        return send(HttpRequest.newBuilder(uri(path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Authorization", "Basic " + credentials)
                .POST(HttpRequest.BodyPublishers.ofString(form)));
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send(HttpRequest.newBuilder(uri(path)));
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }
}

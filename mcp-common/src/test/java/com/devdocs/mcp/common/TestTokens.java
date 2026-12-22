package com.devdocs.mcp.common;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Stands in for mcp-governance: publishes a signing key and issues tokens like the real service. */
public final class TestTokens {

    private static final RSAKey KEY = newKey();
    private static final FakeUpstream GOVERNANCE = new FakeUpstream();

    static {
        GOVERNANCE.answer(200, new JWKSet(KEY.toPublicJWK()).toString());
    }

    private TestTokens() {
    }

    /** Makes the server under test trust these tokens. */
    public static void trustedBy(DynamicPropertyRegistry registry) {
        registry.add("MCP_GOVERNANCE_URL", GOVERNANCE::url);
    }

    public static String token(String server, String... scopes) {
        return token(KEY, GOVERNANCE.url(), server, Duration.ofMinutes(5), scopes);
    }

    static String expired(String server, String... scopes) {
        return token(KEY, GOVERNANCE.url(), server, Duration.ofMinutes(-5), scopes);
    }

    static String fromOtherIssuer(String server, String... scopes) {
        return token(KEY, "http://localhost:1", server, Duration.ofMinutes(5), scopes);
    }

    /** Claims to be signed with the trusted key, but is not. */
    static String forged(String server, String... scopes) {
        return token(newKey(), GOVERNANCE.url(), server, Duration.ofMinutes(5), scopes);
    }

    private static String token(RSAKey key, String issuer, String server, Duration lifetime, String... scopes) {
        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .subject("test-client")
                .audience(server)
                .issueTime(Date.from(now.minus(Duration.ofMinutes(10))))
                .expirationTime(Date.from(now.plus(lifetime)));
        if (scopes.length > 0) {
            claims.claim("scope", List.of(scopes));
        }
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(KEY.getKeyID()).build(),
                claims.build());
        try {
            jwt.sign(new RSASSASigner(key));
        } catch (JOSEException exception) {
            throw new IllegalStateException(exception);
        }
        return jwt.serialize();
    }

    private static RSAKey newKey() {
        try {
            return new RSAKeyGenerator(2048).keyID("test-key").generate();
        } catch (JOSEException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

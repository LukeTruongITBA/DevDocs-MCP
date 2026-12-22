package com.devdocs.mcp.governance;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AuthenticationEventPublisher;
import org.springframework.security.authentication.DefaultAuthenticationEventPublisher;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationFailureBadCredentialsEvent;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientCredentialsAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Issues access tokens for the MCP servers (OAuth 2.0 client credentials). The registered client, its
 * scopes and the lifetime of a token are in {@code application.yaml}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GovernanceProperties.class)
class TokenServiceConfiguration {

    private static final Logger log = LoggerFactory.getLogger(TokenServiceConfiguration.class);

    /**
     * Only the endpoints that are used. The others that Spring Security brings along, such as revocation,
     * would give wrong answers, because {@link StatelessAuthorizationService} remembers no token.
     */
    @Bean
    @Order(1)
    SecurityFilterChain tokenEndpoints(HttpSecurity http) {
        return http
                .securityMatcher("/oauth2/token", "/oauth2/jwks")
                .oauth2AuthorizationServer(Customizer.withDefaults())
                .authorizeHttpRequests(requests -> requests.anyRequest().authenticated())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .build();
    }

    @Bean
    @Order(2)
    SecurityFilterChain everythingElse(HttpSecurity http) {
        return http
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/error").permitAll()
                        .anyRequest().denyAll())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .build();
    }

    /**
     * Every token is for exactly one server, so that a server cannot use a token it receives to call
     * another one. The client names the server with {@code resource} (RFC 8707).
     */
    @Bean
    OAuth2TokenCustomizer<JwtEncodingContext> audience(GovernanceProperties properties) {
        return context -> {
            OAuth2ClientCredentialsAuthenticationToken request = context.getAuthorizationGrant();
            if (!(request.getAdditionalParameters().get("resource") instanceof String server)
                    || !properties.servers().contains(server)) {
                throw new OAuth2AuthenticationException(new OAuth2Error("invalid_target",
                        "resource must name one of the servers " + properties.servers(), null));
            }
            context.getClaims().audience(List.of(server));
            log.info("Token issued: client={}, server={}, scopes={}",
                    context.getRegisteredClient().getClientId(), server, context.getAuthorizedScopes());
        };
    }

    /** Tokens are signed and short-lived, so nothing looks them up again. */
    @Bean
    OAuth2AuthorizationService authorizationService() {
        return new StatelessAuthorizationService();
    }

    /** Also reports the failures that Spring Security knows no event for, such as a scope that is not allowed. */
    @Bean
    AuthenticationEventPublisher authenticationEventPublisher(ApplicationEventPublisher events) {
        DefaultAuthenticationEventPublisher publisher = new DefaultAuthenticationEventPublisher(events);
        publisher.setDefaultAuthenticationFailureEvent(AuthenticationFailureBadCredentialsEvent.class);
        return publisher;
    }

    @EventListener
    void logRefusal(AbstractAuthenticationFailureEvent event) {
        String reason = event.getException() instanceof OAuth2AuthenticationException exception
                ? exception.getError().getErrorCode()
                : event.getException().getClass().getSimpleName();
        log.warn("Token refused: reason={}", reason);
    }
}

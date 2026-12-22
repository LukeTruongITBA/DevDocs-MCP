package com.devdocs.mcp.common;

import jakarta.servlet.DispatcherType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Requires an access token from mcp-governance for every request except health and info. Which issuer
 * and audience are accepted is configured under {@code spring.security.oauth2.resourceserver.jwt}.
 * {@link JsonSchemaTool} then checks the scope of each tool call.
 *
 * <p>A server that forgets to import this class still refuses requests without credentials, because
 * that is the default of Spring Security.
 */
@Configuration(proxyBeanMethods = false)
public class McpSecurityConfiguration {

    private static final Logger log = LoggerFactory.getLogger(McpSecurityConfiguration.class);

    @Bean
    SecurityFilterChain tokenRequired(HttpSecurity http) {
        return http
                .authorizeHttpRequests(requests -> requests
                        // Later steps of a request that was already checked when it arrived.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(server -> server
                        .jwt(Customizer.withDefaults())
                        .authenticationEntryPoint(refusal()))
                // Safe without a CSRF token: browsers never attach a bearer token by themselves.
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .build();
    }

    private static AuthenticationEntryPoint refusal() {
        BearerTokenAuthenticationEntryPoint standardAnswer = new BearerTokenAuthenticationEntryPoint();
        return (request, response, exception) -> {
            log.warn("Request refused: method={}, reason={}", request.getMethod(), exception.getMessage());
            standardAnswer.commence(request, response, exception);
        };
    }
}

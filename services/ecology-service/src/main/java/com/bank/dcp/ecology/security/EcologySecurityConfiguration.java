package com.bank.dcp.ecology.security;

import java.io.IOException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.converter.RsaKeyConverters;

@Configuration
@EnableWebSecurity
public class EcologySecurityConfiguration {

    @Bean
    JwtDecoder jwtDecoder(
            @Value("${auth.jwt.public-key-location}") Resource publicKeyResource,
            @Value("${auth.jwt.issuer:dcp-auth}") String issuer,
            @Value("${auth.jwt.audience:dcp-api}") String audience) {
        RSAPublicKey publicKey = readPublicKey(publicKeyResource);
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(publicKey).build();
        OAuth2TokenValidator<Jwt> issuerValidator = JwtValidators.createDefaultWithIssuer(issuer);
        OAuth2TokenValidator<Jwt> audienceValidator = jwt -> jwt.getAudience() != null
                && jwt.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid JWT audience", null));
        OAuth2TokenValidator<Jwt> expiryRequired = jwt -> jwt.getExpiresAt() != null
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "JWT expiration is required", null));
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(issuerValidator,
                new JwtTimestampValidator(Duration.ZERO), audienceValidator, expiryRequired));
        return decoder;
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            Collection<String> roles = jwt.getClaimAsStringList("roles");
            if (roles == null) {
                return List.of();
            }
            return roles.stream()
                    .map(role -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + role))
                    .toList();
        });
        return converter;
    }

    @Bean
    SecurityFilterChain ecologySecurityFilterChain(
            HttpSecurity http,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            ObjectMapper objectMapper,
            @Value("${docs.enabled:true}") boolean docsEnabled,
            @Value("${dcp.prometheus.enabled:false}") boolean prometheusEnabled) throws Exception {
        AuthenticationEntryPoint authenticationEntryPoint = problemAuthenticationEntryPoint(objectMapper);
        AccessDeniedHandler accessDeniedHandler = problemAccessDeniedHandler(objectMapper);

        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus")
                        .access((authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(prometheusEnabled))
                        .requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config")
                        .access((authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(
                                docsEnabled))
                        .requestMatchers(HttpMethod.POST, "/api/v1/ecology/sources/{id}/inventory", "/api/v1/ecology/retention-policies", "/api/v1/ecology/retention/evaluate")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/ecology/retention-policies/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/inventory/jobs", "/api/v1/ecology/inventory/jobs/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "AUDITOR")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/retention-policies")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/retention/actions")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN", "AUDITOR")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ecology/retention/actions/{id}/approve", "/api/v1/ecology/retention/actions/{id}/execute")
                        .hasAnyRole("ADMIN", "STORAGE_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/audit/events")
                        .hasAnyRole("ADMIN", "AUDITOR")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/monitoring/server-latest/{serverId}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN", "AUDITOR", "USER")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ecology/analysis/run", "/api/v1/ecology/analysis/duplicates/run", "/api/v1/ecology/analysis/dark-data/run", "/api/v1/ecology/quality/check", "/api/v1/ecology/quality-profiles", "/api/v1/ecology/recalculate", "/api/v1/ecology/storage-cost-profiles", "/api/v1/ecology/energy-factors")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/analysis/runs", "/api/v1/ecology/analysis/runs/{id}", "/api/v1/ecology/duplicates", "/api/v1/ecology/versions", "/api/v1/ecology/dark-data", "/api/v1/ecology/quality/results")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "AUDITOR")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/quality-profiles", "/api/v1/ecology/storage-cost-profiles", "/api/v1/ecology/energy-factors")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/metrics/current", "/api/v1/ecology/metrics/history", "/api/v1/ecology/index/current", "/api/v1/ecology/index/history", "/api/v1/ecology/recommendations")
                        .hasAnyRole("USER", "STORAGE_ADMIN", "DATA_STEWARD", "AUDITOR", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/ecology/recommendations/{id}/apply")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN")
                        .requestMatchers(HttpMethod.GET, "/api/v1/ecology/reports/ecology")
                        .hasAnyRole("ADMIN", "AUDITOR")
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/ecology/sources", "/api/v1/ecology/sources/{id}",
                                "/api/v1/ecology/data-objects", "/api/v1/ecology/data-objects/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "AUDITOR")
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/ecology/sources", "/api/v1/ecology/data-objects")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.PATCH,
                                "/api/v1/ecology/sources/{id}", "/api/v1/ecology/data-objects/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.DELETE,
                                "/api/v1/ecology/sources/{id}", "/api/v1/ecology/data-objects/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .requestMatchers("/api/v1/**").denyAll()
                        .anyRequest().denyAll())
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        return http.build();
    }

    private AuthenticationEntryPoint problemAuthenticationEntryPoint(ObjectMapper objectMapper) {
        return (request, response, exception) -> writeProblem(objectMapper, response,
                HttpServletResponse.SC_UNAUTHORIZED, "AUTHENTICATION_ERROR", "Authentication required",
                com.bank.dcp.ecology.common.RequestTraceFilter.traceId(request));
    }

    private AccessDeniedHandler problemAccessDeniedHandler(ObjectMapper objectMapper) {
        return (request, response, exception) -> {
            writeProblem(objectMapper, response, HttpServletResponse.SC_FORBIDDEN,
                    "AUTHORIZATION_ERROR", "Access denied", com.bank.dcp.ecology.common.RequestTraceFilter.traceId(request));
        };
    }

    private void writeProblem(ObjectMapper objectMapper, HttpServletResponse response,
                              int status, String code, String message, String requestId) throws IOException {
        response.setStatus(status);
        if (status == HttpServletResponse.SC_UNAUTHORIZED) response.setHeader("WWW-Authenticate", "Bearer");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), Map.of(
                "type", "about:blank",
                "title", status == HttpServletResponse.SC_UNAUTHORIZED ? "Unauthorized" : "Forbidden",
                "status", status,
                "code", code,
                "message", message,
                "traceId", requestId == null || requestId.isBlank() ? UUID.randomUUID().toString() : requestId,
                "timestamp", Instant.now().toString(),
                "details", List.of()));
    }

    private RSAPublicKey readPublicKey(Resource resource) {
        try (var inputStream = resource.getInputStream()) {
            return RsaKeyConverters.x509().convert(inputStream);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to read JWT public key", exception);
        }
    }
}

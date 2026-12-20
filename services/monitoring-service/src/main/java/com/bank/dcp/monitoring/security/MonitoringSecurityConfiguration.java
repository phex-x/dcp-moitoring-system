package com.bank.dcp.monitoring.security;

import java.io.IOException;
import jakarta.servlet.http.HttpServletRequest;
import com.bank.dcp.monitoring.common.MonitoringProblems;
import org.springframework.http.HttpStatus;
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
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.converter.RsaKeyConverters;

@Configuration
@EnableWebSecurity
public class MonitoringSecurityConfiguration {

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
    SecurityFilterChain monitoringSecurityFilterChain(
            HttpSecurity http,
            JwtAuthenticationConverter jwtAuthenticationConverter,
            ObjectMapper objectMapper,
            @Value("${docs.enabled:true}") boolean docsEnabled,
            @Value("${dcp-backend.prometheus-enabled:false}") boolean prometheusEnabled) throws Exception {
        AuthenticationEntryPoint authenticationEntryPoint = problemAuthenticationEntryPoint(objectMapper);
        AccessDeniedHandler accessDeniedHandler = problemAccessDeniedHandler(objectMapper);

        http.csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/info").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus")
                        .access((authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(prometheusEnabled))
                        .requestMatchers(HttpMethod.GET, "/api/v1/monitoring/audit/events")
                        .hasAnyRole("ADMIN", "AUDITOR")
                        .requestMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config")
                        .access((authentication, context) -> new org.springframework.security.authorization.AuthorizationDecision(
                                docsEnabled))
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/data-centers", "/api/v1/data-centers/**",
                                "/api/v1/racks", "/api/v1/racks/**",
                                "/api/v1/servers", "/api/v1/servers/**",
                                "/api/v1/sources", "/api/v1/sources/**",
                                "/api/v1/collector/jobs", "/api/v1/collector/jobs/**",
                                "/api/v1/dashboard", "/api/v1/dashboard/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN", "AUDITOR")
                        .requestMatchers(HttpMethod.GET, "/api/v1/measurements", "/api/v1/measurements/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN", "AUDITOR", "DATA_STEWARD")
                        .requestMatchers(HttpMethod.POST, "/api/v1/measurements", "/api/v1/measurements/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .requestMatchers(HttpMethod.POST, "/api/v1/sources", "/api/v1/sources/**",
                                "/api/v1/collector/jobs", "/api/v1/collector/jobs/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .requestMatchers(HttpMethod.POST,
                                "/api/v1/data-centers", "/api/v1/racks", "/api/v1/servers")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/data-centers/**", "/api/v1/racks/**",
                                "/api/v1/servers/**", "/api/v1/sources/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .requestMatchers(HttpMethod.PUT, "/api/v1/data-centers/**", "/api/v1/racks/**",
                                "/api/v1/servers/**", "/api/v1/sources/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .requestMatchers(HttpMethod.DELETE, "/api/v1/data-centers/**", "/api/v1/racks/**",
                                "/api/v1/servers/**", "/api/v1/sources/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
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
        return (request, response, exception) -> writeProblem(objectMapper, request, response,
                HttpServletResponse.SC_UNAUTHORIZED, "AUTHENTICATION_ERROR", "Требуется аутентификация");
    }

    private AccessDeniedHandler problemAccessDeniedHandler(ObjectMapper objectMapper) {
        return (request, response, exception) -> {
            boolean anonymous = request.getHeader("Authorization") == null;
            writeProblem(objectMapper, request, response,
                    anonymous ? HttpServletResponse.SC_UNAUTHORIZED : HttpServletResponse.SC_FORBIDDEN,
                    anonymous ? "AUTHENTICATION_ERROR" : "AUTHORIZATION_ERROR",
                    anonymous ? "Требуется аутентификация" : "Недостаточно прав");
        };
    }

    private void writeProblem(ObjectMapper objectMapper, HttpServletRequest request, HttpServletResponse response,
                              int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        if (status == HttpServletResponse.SC_UNAUTHORIZED) response.setHeader("WWW-Authenticate", "Bearer");
        var problem = MonitoringProblems.create(request, HttpStatus.valueOf(status), code, message, List.of());
        response.setHeader("X-Request-Id", String.valueOf(problem.getProperties().get("traceId")));
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private RSAPublicKey readPublicKey(Resource resource) {
        try (var inputStream = resource.getInputStream()) {
            return RsaKeyConverters.x509().convert(inputStream);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to read JWT public key", exception);
        }
    }
}

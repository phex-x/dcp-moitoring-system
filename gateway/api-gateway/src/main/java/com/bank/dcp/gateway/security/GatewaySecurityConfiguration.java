package com.bank.dcp.gateway.security;

import java.io.IOException;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.core.convert.converter.Converter;
import reactor.core.publisher.Mono;

@Configuration
@EnableWebFluxSecurity
public class GatewaySecurityConfiguration {

    @Bean
    ReactiveJwtDecoder jwtDecoder(
            @Value("${auth.jwt.public-key-location}") Resource publicKeyResource,
            @Value("${auth.jwt.issuer:dcp-auth}") String issuer,
            @Value("${auth.jwt.audience:dcp-api}") String audience) {
        RSAPublicKey publicKey = readPublicKey(publicKeyResource);
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withPublicKey(publicKey).build();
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
    Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtAuthenticationConverter() {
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
        return new ReactiveJwtAuthenticationConverterAdapter(converter);
    }

    @Bean
    SecurityWebFilterChain gatewaySecurityFilterChain(
            ServerHttpSecurity http,
            Converter<Jwt, Mono<AbstractAuthenticationToken>> jwtAuthenticationConverter,
            ObjectMapper objectMapper,
            @Value("${docs.enabled:true}") boolean apiDocsEnabled,
            @Value("${dcp.prometheus.enabled:false}") boolean prometheusEnabled,
            @Value("${management.server.port:0}") int managementPort,
            @Value("${server.port:8080}") int applicationPort) {
        ServerAuthenticationEntryPoint authenticationEntryPoint = (exchange, exception) ->
                writeProblem(objectMapper, exchange, HttpStatus.UNAUTHORIZED, "AUTHENTICATION_ERROR", "Authentication required");
        ServerAccessDeniedHandler accessDeniedHandler = (exchange, exception) ->
                writeProblem(objectMapper, exchange, HttpStatus.FORBIDDEN, "AUTHORIZATION_ERROR", "Access denied");

        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(authorize -> authorize
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/actuator/info").permitAll()
                        .pathMatchers(HttpMethod.GET, "/actuator/prometheus")
                        .access((authentication, context) -> Mono.just(new AuthorizationDecision(
                                prometheusEnabled && managementPort > 0 && managementPort != applicationPort
                                        && context.getExchange().getRequest().getLocalAddress() != null
                                        && context.getExchange().getRequest().getLocalAddress().getPort() == managementPort)))
                        .pathMatchers(HttpMethod.GET, "/swagger-ui.html", "/swagger-ui/**", "/webjars/swagger-ui/**",
                                "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
                                "/v3/api-docs/auth-service", "/v3/api-docs/monitoring-service",
                                "/v3/api-docs/ecology-service")
                        .access((authentication, context) -> Mono.just(new AuthorizationDecision(apiDocsEnabled)))
                        .pathMatchers(HttpMethod.POST,
                                "/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh").permitAll()
                        .pathMatchers("/api/v1/auth/logout", "/api/v1/auth/me").authenticated()
                        .pathMatchers("/api/v1/users", "/api/v1/users/**", "/api/v1/roles").hasRole("ADMIN")
                        .pathMatchers("/api/v1/audit/auth").hasAnyRole("AUDITOR", "ADMIN")
                        .pathMatchers(HttpMethod.POST, "/api/v1/ecology/sources/{id}/inventory", "/api/v1/ecology/retention-policies", "/api/v1/ecology/retention/evaluate")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.PATCH, "/api/v1/ecology/retention-policies/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/inventory/jobs", "/api/v1/ecology/inventory/jobs/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "AUDITOR")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/retention-policies")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/retention/actions")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN", "AUDITOR")
                        .pathMatchers(HttpMethod.POST, "/api/v1/ecology/retention/actions/{id}/approve", "/api/v1/ecology/retention/actions/{id}/execute")
                        .hasAnyRole("ADMIN", "STORAGE_ADMIN")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/audit/events", "/api/v1/monitoring/audit/events")
                        .hasAnyRole("ADMIN", "AUDITOR")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/monitoring/server-latest/{serverId}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN", "AUDITOR", "USER")
                        .pathMatchers(HttpMethod.POST, "/api/v1/ecology/analysis/run", "/api/v1/ecology/analysis/duplicates/run", "/api/v1/ecology/analysis/dark-data/run", "/api/v1/ecology/quality/check", "/api/v1/ecology/quality-profiles", "/api/v1/ecology/recalculate", "/api/v1/ecology/storage-cost-profiles", "/api/v1/ecology/energy-factors")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/analysis/runs", "/api/v1/ecology/analysis/runs/{id}", "/api/v1/ecology/duplicates", "/api/v1/ecology/versions", "/api/v1/ecology/dark-data", "/api/v1/ecology/quality/results")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "AUDITOR")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/quality-profiles", "/api/v1/ecology/storage-cost-profiles", "/api/v1/ecology/energy-factors")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/metrics/current", "/api/v1/ecology/metrics/history", "/api/v1/ecology/index/current", "/api/v1/ecology/index/history", "/api/v1/ecology/recommendations")
                        .hasAnyRole("USER", "STORAGE_ADMIN", "DATA_STEWARD", "AUDITOR", "ADMIN")
                        .pathMatchers(HttpMethod.POST, "/api/v1/ecology/recommendations/{id}/apply")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/reports/ecology")
                        .hasAnyRole("ADMIN", "AUDITOR")
                        .pathMatchers(HttpMethod.GET, "/api/v1/ecology/sources", "/api/v1/ecology/sources/{id}",
                                "/api/v1/ecology/data-objects", "/api/v1/ecology/data-objects/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD", "AUDITOR")
                        .pathMatchers(HttpMethod.POST, "/api/v1/ecology/sources", "/api/v1/ecology/data-objects")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.PATCH, "/api/v1/ecology/sources/{id}", "/api/v1/ecology/data-objects/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.DELETE, "/api/v1/ecology/sources/{id}", "/api/v1/ecology/data-objects/{id}")
                        .hasAnyRole("ADMIN", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.GET,
                                "/api/v1/data-centers", "/api/v1/data-centers/**",
                                "/api/v1/racks", "/api/v1/racks/**",
                                "/api/v1/servers", "/api/v1/servers/**",
                                "/api/v1/sources", "/api/v1/sources/**",
                                "/api/v1/collector/jobs", "/api/v1/collector/jobs/**",
                                "/api/v1/dashboard", "/api/v1/dashboard/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN", "AUDITOR")
                        .pathMatchers(HttpMethod.GET, "/api/v1/measurements", "/api/v1/measurements/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN", "AUDITOR", "DATA_STEWARD")
                        .pathMatchers(HttpMethod.POST, "/api/v1/measurements", "/api/v1/measurements/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .pathMatchers(HttpMethod.POST, "/api/v1/data-centers", "/api/v1/racks", "/api/v1/servers",
                                "/api/v1/sources", "/api/v1/sources/**",
                                "/api/v1/collector/jobs", "/api/v1/collector/jobs/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .pathMatchers(HttpMethod.PATCH, "/api/v1/data-centers/**", "/api/v1/racks/**",
                                "/api/v1/servers/**", "/api/v1/sources/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .pathMatchers(HttpMethod.PUT, "/api/v1/data-centers/**", "/api/v1/racks/**",
                                "/api/v1/servers/**", "/api/v1/sources/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .pathMatchers(HttpMethod.DELETE, "/api/v1/data-centers/**", "/api/v1/racks/**",
                                "/api/v1/servers/**", "/api/v1/sources/**")
                        .hasAnyRole("STORAGE_ADMIN", "ADMIN")
                        .pathMatchers("/api/v1/**").denyAll()
                        .anyExchange().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .build();
    }

    private Mono<Void> writeProblem(ObjectMapper objectMapper, ServerWebExchange exchange,
                                    HttpStatus status, String code, String message) {
        String requestId = RequestCorrelationFilter.normalize(
                exchange.getRequest().getHeaders().getFirst(RequestCorrelationFilter.HEADER));
        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(Map.of(
                    "type", "about:blank",
                    "title", status.getReasonPhrase(),
                    "status", status.value(),
                    "code", code,
                    "message", message,
                    "traceId", requestId,
                    "timestamp", Instant.now().toString(),
                    "details", List.of()));
        } catch (IOException exception) {
            return Mono.error(exception);
        }

        exchange.getResponse().getHeaders().set(RequestCorrelationFilter.HEADER, requestId);
        exchange.getResponse().setStatusCode(status);
        exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        DataBuffer buffer = exchange.getResponse().bufferFactory().wrap(body);
        return exchange.getResponse().writeWith(Mono.just(buffer));
    }

    private RSAPublicKey readPublicKey(Resource resource) {
        try (var inputStream = resource.getInputStream()) {
            return RsaKeyConverters.x509().convert(inputStream);
        } catch (IOException exception) {
            throw new IllegalStateException("Unable to read JWT public key", exception);
        }
    }
}

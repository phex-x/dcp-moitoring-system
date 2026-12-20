package com.bank.dcp.gateway.security;

import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@WebFluxTest(controllers = GatewayHttpSecurityTest.AcceptedRequestController.class)
@Import({GatewaySecurityConfiguration.class, GatewayHttpSecurityTest.AcceptedRequestController.class})
class GatewayHttpSecurityTest {
    private static final String ID = "d5c6e19c-cba8-4ed1-b33e-88b39a9c4877";
    @Autowired WebTestClient client;
    @MockitoBean ReactiveJwtDecoder decoder;

    @BeforeEach
    void tokens() {
        client = client.mutate().baseUrl("http://localhost").build();
        when(decoder.decode(any())).thenAnswer(invocation -> Mono.just(Jwt.withTokenValue(invocation.getArgument(0))
                .header("alg", "RS256").subject(ID).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(900))
                .claim("roles", List.of(invocation.getArgument(0, String.class))).build()));
    }

    @Test
    void ecologyAnalysisRoutesFollowExplicitRoleGroups() {
        for (String role : List.of("ADMIN", "DATA_STEWARD", "AUDITOR", "STORAGE_ADMIN", "USER")) {
            boolean steward = List.of("ADMIN", "DATA_STEWARD").contains(role);
            for (String path : List.of("metrics/history", "index/current", "recommendations")) {
                client.get().uri("/api/v1/ecology/" + path).headers(h -> h.setBearerAuth(role))
                        .exchange().expectStatus().is2xxSuccessful();
            }
            client.get().uri("/api/v1/ecology/quality-profiles").headers(h -> h.setBearerAuth(role))
                    .exchange().expectStatus().isEqualTo(steward ? HttpStatus.NO_CONTENT : HttpStatus.FORBIDDEN);
            client.post().uri("/api/v1/ecology/recalculate").headers(h -> h.setBearerAuth(role))
                    .exchange().expectStatus().isEqualTo(steward ? HttpStatus.NO_CONTENT : HttpStatus.FORBIDDEN);
            client.post().uri("/api/v1/ecology/recommendations/" + ID + "/apply").headers(h -> h.setBearerAuth(role))
                    .exchange().expectStatus().isEqualTo(steward || role.equals("STORAGE_ADMIN") ? HttpStatus.NO_CONTENT : HttpStatus.FORBIDDEN);
            client.get().uri("/api/v1/ecology/reports/ecology").headers(h -> h.setBearerAuth(role))
                    .exchange().expectStatus().isEqualTo(List.of("ADMIN", "AUDITOR").contains(role) ? HttpStatus.NO_CONTENT : HttpStatus.FORBIDDEN);
        }
    }

    static Stream<Arguments> reads() {
        return Stream.of("ADMIN", "STORAGE_ADMIN", "AUDITOR", "DATA_STEWARD", "USER")
                .flatMap(role -> Stream.of("/api/v1/data-centers", "/api/v1/racks", "/api/v1/servers",
                                "/api/v1/sources", "/api/v1/collector/jobs", "/api/v1/dashboard/data-centers/" + ID + "/summary",
                                "/api/v1/measurements", "/api/v1/measurements/series", "/api/v1/measurements/aggregate")
                        .map(path -> Arguments.of(role, path,
                                role.equals("USER") || role.equals("DATA_STEWARD") && !path.startsWith("/api/v1/measurements")
                                        ? 403 : 204)));
    }

    @ParameterizedTest
    @MethodSource("reads")
    void readsRespectRoleMatrix(String role, String path, int expected) {
        var response = client.get().uri(path).headers(headers -> headers.setBearerAuth(role)).exchange()
                .expectStatus().isEqualTo(expected);
        if (expected == 403) response.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("AUTHORIZATION_ERROR");
    }

    static Stream<Arguments> writes() {
        return Stream.of("ADMIN", "STORAGE_ADMIN", "AUDITOR", "DATA_STEWARD", "USER")
                .flatMap(role -> Stream.of("POST", "PATCH", "DELETE")
                        .map(method -> Arguments.of(role, method,
                                role.equals("ADMIN") || role.equals("STORAGE_ADMIN") ? 204 : 403)));
    }

    @ParameterizedTest
    @MethodSource("writes")
    void writesRespectRoleMatrix(String role, String method, int expected) {
        String path = method.equals("POST") ? "/api/v1/data-centers" : "/api/v1/data-centers/" + ID;
        client.method(HttpMethod.valueOf(method)).uri(path).headers(headers -> headers.setBearerAuth(role))
                .exchange().expectStatus().isEqualTo(expected);
    }

    @Test
    void anonymousPublicAuthIsAllowedAndProtectedRoutesReturnProblem() {
        for (String action : List.of("register", "login", "refresh")) {
            client.post().uri("/api/v1/auth/" + action).exchange().expectStatus().isNoContent();
        }
        client.get().uri("/api/v1/servers").header("X-User-Roles", "ADMIN").exchange()
                .expectStatus().isUnauthorized().expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo("AUTHENTICATION_ERROR")
                .jsonPath("$.traceId").isNotEmpty().jsonPath("$.timestamp").isNotEmpty();
    }

    @Test
    void monitoringAuditAndTopServersUseExplicitRoleMatrix() {
        for (String role : List.of("ADMIN", "STORAGE_ADMIN", "AUDITOR", "DATA_STEWARD", "USER")) {
            client.get().uri("/api/v1/monitoring/audit/events").headers(h -> h.setBearerAuth(role))
                    .exchange().expectStatus().isEqualTo(List.of("ADMIN", "AUDITOR").contains(role) ? 204 : 403);
            client.get().uri("/api/v1/dashboard/data-centers/" + ID + "/top-servers").headers(h -> h.setBearerAuth(role))
                    .exchange().expectStatus().isEqualTo(List.of("ADMIN", "AUDITOR", "STORAGE_ADMIN").contains(role) ? 204 : 403);
        }
        client.get().uri("/api/v1/monitoring/audit/events").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void authAdministrationAndAuditEnforceDistinctRoles() {
        client.get().uri("/api/v1/auth/me").headers(h -> h.setBearerAuth("USER"))
                .exchange().expectStatus().isNoContent();
        client.get().uri("/api/v1/users").headers(h -> h.setBearerAuth("AUDITOR"))
                .exchange().expectStatus().isForbidden();
        client.get().uri("/api/v1/users").headers(h -> h.setBearerAuth("ADMIN"))
                .exchange().expectStatus().isNoContent();
        client.get().uri("/api/v1/audit/auth").headers(h -> h.setBearerAuth("AUDITOR"))
                .exchange().expectStatus().isNoContent();
        client.get().uri("/api/v1/audit/auth").headers(h -> h.setBearerAuth("USER"))
                .exchange().expectStatus().isForbidden();
    }

    @Test
    void ecologyHasItsOwnReadAndWriteRoleMatrix() {
        for (String role : List.of("ADMIN", "DATA_STEWARD", "AUDITOR", "STORAGE_ADMIN", "USER")) {
            for (String collection : List.of("/api/v1/ecology/sources", "/api/v1/ecology/data-objects")) {
                boolean read = List.of("ADMIN", "DATA_STEWARD", "AUDITOR").contains(role);
                boolean write = List.of("ADMIN", "DATA_STEWARD").contains(role);
                for (String path : List.of(collection, collection + "/" + ID)) {
                    client.get().uri(path).headers(h -> h.setBearerAuth(role)).exchange()
                            .expectStatus().isEqualTo(read ? 204 : 403);
                }
                client.post().uri(collection).headers(h -> h.setBearerAuth(role)).exchange()
                        .expectStatus().isEqualTo(write ? 204 : 403);
                for (String method : List.of("PATCH", "DELETE")) {
                    client.method(HttpMethod.valueOf(method)).uri(collection + "/" + ID)
                            .headers(h -> h.setBearerAuth(role)).exchange()
                            .expectStatus().isEqualTo(write ? 204 : 403);
                }
            }
        }
        client.get().uri("/api/v1/ecology/sources").exchange().expectStatus().isUnauthorized();
        client.get().uri("/api/v1/ecology/sources/" + ID + "/inventory").headers(h -> h.setBearerAuth("ADMIN"))
                .exchange().expectStatus().isForbidden();
        client.put().uri("/api/v1/ecology/sources/" + ID).headers(h -> h.setBearerAuth("ADMIN"))
                .exchange().expectStatus().isForbidden();
    }

    @Test
    void unknownPathsAreDeniedEvenForAdmin() {
        client.get().uri("/api/v1/unconfigured").headers(h -> h.setBearerAuth("ADMIN"))
                .exchange().expectStatus().isForbidden();
        client.get().uri("/unconfigured").headers(h -> h.setBearerAuth("ADMIN"))
                .exchange().expectStatus().isForbidden();
    }

    @RestController
    static class AcceptedRequestController {
        @RequestMapping("/**")
        @ResponseStatus(HttpStatus.NO_CONTENT)
        void accepted() { }
    }
}

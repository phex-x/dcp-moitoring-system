package com.bank.dcp.gateway.security;

import java.time.Instant;
import java.util.List;
import java.util.Set;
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

@WebFluxTest(controllers = GatewayAnalysisAccessTest.AcceptedRequestController.class)
@Import({GatewaySecurityConfiguration.class, GatewayAnalysisAccessTest.AcceptedRequestController.class})
class GatewayAnalysisAccessTest {
    @Autowired WebTestClient client;
    @MockitoBean ReactiveJwtDecoder decoder;
    private static final String BASE = "/api/v1/ecology";
    private static final String ID = "d5c6e19c-cba8-4ed1-b33e-88b39a9c4877";
    private static final Set<String> WRITE = Set.of("ADMIN", "DATA_STEWARD");
    private static final Set<String> ANALYZE = Set.of("ADMIN", "DATA_STEWARD", "AUDITOR");
    private static final Set<String> ALL = Set.of("ADMIN", "DATA_STEWARD", "AUDITOR", "STORAGE_ADMIN", "USER");
    private static final Set<String> APPLY = Set.of("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN");
    private static final Set<String> REPORT = Set.of("ADMIN", "AUDITOR");
    record Endpoint(String method, String path, Set<String> roles, int allowedStatus, String body) {
        @Override public String toString() { return method + " " + path; }
    }
    static Stream<Arguments> accessMatrix() {
        return Stream.of(
                new Endpoint("POST", "/analysis/run", WRITE, 400, "{\"staleDays\":0}"),
                new Endpoint("POST", "/analysis/duplicates/run", WRITE, 400, "{\"staleDays\":0}"),
                new Endpoint("POST", "/analysis/dark-data/run", WRITE, 400, "{\"staleDays\":0}"),
                new Endpoint("POST", "/quality/check", WRITE, 400, "{\"staleDays\":0}"),
                new Endpoint("GET", "/analysis/runs", ANALYZE, 200, null),
                new Endpoint("GET", "/analysis/runs/" + ID + "", ANALYZE, 404, null),
                new Endpoint("GET", "/duplicates?runId=" + ID + "", ANALYZE, 404, null),
                new Endpoint("GET", "/versions?runId=" + ID + "", ANALYZE, 404, null),
                new Endpoint("GET", "/dark-data?runId=" + ID + "", ANALYZE, 404, null),
                new Endpoint("GET", "/quality/results?runId=" + ID + "", ANALYZE, 404, null),
                new Endpoint("GET", "/quality-profiles", WRITE, 200, null),
                new Endpoint("POST", "/quality-profiles", WRITE, 400, "{}"),
                new Endpoint("POST", "/recalculate", WRITE, 400, "{}"),
                new Endpoint("GET", "/metrics/current?sourceId=" + ID + "", ALL, 404, null),
                new Endpoint("GET", "/metrics/history", ALL, 200, null),
                new Endpoint("GET", "/index/current?sourceId=" + ID + "", ALL, 404, null),
                new Endpoint("GET", "/index/history", ALL, 200, null),
                new Endpoint("GET", "/storage-cost-profiles", WRITE, 200, null),
                new Endpoint("POST", "/storage-cost-profiles", WRITE, 400, "{}"),
                new Endpoint("GET", "/energy-factors", WRITE, 200, null),
                new Endpoint("POST", "/energy-factors", WRITE, 400, "{}"),
                new Endpoint("GET", "/recommendations?snapshotId=" + ID + "", ALL, 404, null),
                new Endpoint("POST", "/recommendations/" + ID + "/apply", APPLY, 404, null),
                new Endpoint("GET", "/reports/ecology?snapshotId=" + ID + "", REPORT, 404, null)
        ).flatMap(endpoint -> Stream.of("ADMIN", "DATA_STEWARD", "AUDITOR", "STORAGE_ADMIN", "USER", "UNKNOWN", "ANONYMOUS")
                .map(role -> Arguments.of(endpoint, role)));
    }

    @BeforeEach
    void signedClaims() {
        client = client.mutate().baseUrl("http://localhost").build();
        when(decoder.decode(any())).thenAnswer(invocation -> Mono.just(Jwt.withTokenValue(invocation.getArgument(0))
                .header("alg", "RS256").subject(ID).issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(900))
                .claim("roles", List.of(invocation.getArgument(0, String.class))).build()));
    }

    @ParameterizedTest(name = "{0} role={1}")
    @MethodSource("accessMatrix")
    void everyAnalysisOperationEnforcesItsOwnRoles(Endpoint endpoint, String role) {
        var request = client.method(HttpMethod.valueOf(endpoint.method())).uri(BASE + endpoint.path());
        if (!role.equals("ANONYMOUS")) request.headers(headers -> headers.setBearerAuth(role));
        int expected = role.equals("ANONYMOUS") ? 401 : endpoint.roles().contains(role) ? 204 : 403;
        var result = request.exchange().expectStatus().isEqualTo(expected);
        if (expected == 401 || expected == 403) result.expectHeader().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .expectBody().jsonPath("$.code").isEqualTo(expected == 401 ? "AUTHENTICATION_ERROR" : "AUTHORIZATION_ERROR");
    }

    @Test
    void unknownPathsAndMethodsCannotInheritAnalysisPermissions() {
        for (String path : Set.of("/analysis/runs/" + ID + "/delete", "/quality/results/extra", "/recommendations/" + ID + "/apply/extra")) {
            client.get().uri(BASE + path).headers(h -> h.setBearerAuth("ADMIN")).exchange().expectStatus().isForbidden();
        }
        client.post().uri(BASE + "/metrics/history").headers(h -> h.setBearerAuth("ADMIN")).exchange().expectStatus().isForbidden();
        client.get().uri(BASE + "/recommendations/" + ID + "/apply").headers(h -> h.setBearerAuth("ADMIN")).exchange().expectStatus().isForbidden();
        client.post().uri(BASE + "/analysis/run").header("X-User-Roles", "ADMIN").exchange().expectStatus().isUnauthorized();
    }

    @RestController
    static class AcceptedRequestController {
        @RequestMapping("/**") @ResponseStatus(HttpStatus.NO_CONTENT)
        void accepted() { }
    }
}

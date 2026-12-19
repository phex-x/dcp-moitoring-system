package com.bank.dcp.ecology.security;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class InventoryRetentionAccessIntegrationTest extends AbstractEcologyIntegrationTest {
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
                new Endpoint("POST", "/sources/" + ID + "/inventory", WRITE, 404, null),
                new Endpoint("GET", "/inventory/jobs", ANALYZE, 200, null),
                new Endpoint("GET", "/inventory/jobs/" + ID, ANALYZE, 404, null),
                new Endpoint("GET", "/retention-policies", WRITE, 200, null),
                new Endpoint("POST", "/retention-policies", WRITE, 400, "{}"),
                new Endpoint("PATCH", "/retention-policies/" + ID, WRITE, 404, "{}"),
                new Endpoint("POST", "/retention/evaluate", WRITE, 400, "{}"),
                new Endpoint("GET", "/retention/actions", Set.of("ADMIN", "DATA_STEWARD", "STORAGE_ADMIN", "AUDITOR"), 200, null),
                new Endpoint("POST", "/retention/actions/" + ID + "/approve", Set.of("ADMIN", "STORAGE_ADMIN"), 404, null),
                new Endpoint("POST", "/retention/actions/" + ID + "/execute", Set.of("ADMIN", "STORAGE_ADMIN"), 404, null),
                new Endpoint("GET", "/audit/events", REPORT, 200, null),
                new Endpoint("GET", "/monitoring/server-latest/" + ID, ALL, 404, null)
        ).flatMap(endpoint -> Stream.of("ADMIN", "DATA_STEWARD", "AUDITOR", "STORAGE_ADMIN", "USER", "UNKNOWN", "ANONYMOUS")
                .map(role -> Arguments.of(endpoint, role)));
    }

    @ParameterizedTest(name = "{0} role={1}")
    @MethodSource("accessMatrix")
    void everyInventoryRetentionOperationEnforcesItsOwnRoles(Endpoint endpoint, String role) throws Exception {
        var request = request(HttpMethod.valueOf(endpoint.method()), BASE + endpoint.path());
        if (!role.equals("ANONYMOUS")) request.header("Authorization", "Bearer " + token(role));
        if (endpoint.body() != null) request.contentType(MediaType.APPLICATION_JSON).content(endpoint.body());
        int expected = role.equals("ANONYMOUS") ? 401 : endpoint.roles().contains(role) ? endpoint.allowedStatus() : 403;
        var result = mvc.perform(request).andExpect(status().is(expected));
        if (expected == 401 || expected == 403) result.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(expected == 401 ? "AUTHENTICATION_ERROR" : "AUTHORIZATION_ERROR"));
    }

    @Test
    void unknownPathsAndMethodsCannotInheritRetentionPermissions() throws Exception {
        for (String path : Set.of("/analysis/runs/" + ID + "/delete", "/quality/results/extra", "/recommendations/" + ID + "/apply/extra")) {
            mvc.perform(get(BASE + path).header("Authorization", "Bearer " + token("ADMIN"))).andExpect(status().isForbidden());
        }
        mvc.perform(post(BASE + "/metrics/history").header("Authorization", "Bearer " + token("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(get(BASE + "/recommendations/" + ID + "/apply").header("Authorization", "Bearer " + token("ADMIN"))).andExpect(status().isForbidden());
        mvc.perform(post(BASE + "/analysis/run").header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }
}

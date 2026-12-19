package com.bank.dcp.ecology.security;

import com.bank.dcp.ecology.AbstractEcologyIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EcologySecurityIntegrationTest extends AbstractEcologyIntegrationTest {
    private static final String SOURCES = "/api/v1/ecology/sources";
    private static final String OBJECTS = "/api/v1/ecology/data-objects";

    @Test
    void realJwtChecksSignatureIssuerAudienceAndRequiredExpiration() throws Exception {
        List<String> invalid = List.of(
                signedToken("other", List.of("dcp-api"), Instant.now().plusSeconds(300), KEY_PAIR.getPrivate(), "ADMIN"),
                signedToken("dcp-auth", List.of("other"), Instant.now().plusSeconds(300), KEY_PAIR.getPrivate(), "ADMIN"),
                signedToken("dcp-auth", null, Instant.now().plusSeconds(300), KEY_PAIR.getPrivate(), "ADMIN"),
                signedToken("dcp-auth", List.of("dcp-api"), null, KEY_PAIR.getPrivate(), "ADMIN"),
                signedToken("dcp-auth", List.of("dcp-api"), Instant.now().minusSeconds(1), KEY_PAIR.getPrivate(), "ADMIN"),
                signedToken("dcp-auth", List.of("dcp-api"), Instant.now().plusSeconds(300), keyPair().getPrivate(), "ADMIN"));
        for (String jwt : invalid) {
            mvc.perform(get(SOURCES).header("Authorization", "Bearer " + jwt))
                    .andExpect(status().isUnauthorized()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("AUTHENTICATION_ERROR"))
                    .andExpect(jsonPath("$.traceId").isNotEmpty()).andExpect(jsonPath("$.timestamp").isNotEmpty());
        }
        mvc.perform(get(SOURCES).header("X-User-Id", UUID.randomUUID().toString()).header("X-User-Roles", "ADMIN"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void actualCatalogEndpointsEnforceRolesForReadsAndWrites() throws Exception {
        for (String role : List.of("ADMIN", "DATA_STEWARD", "AUDITOR", "STORAGE_ADMIN", "USER")) {
            String jwt = "Bearer " + token(role);
            boolean read = List.of("ADMIN", "DATA_STEWARD", "AUDITOR").contains(role);
            boolean write = List.of("ADMIN", "DATA_STEWARD").contains(role);
            for (String collection : List.of(SOURCES, OBJECTS)) {
                mvc.perform(get(collection).header("Authorization", jwt)).andExpect(status().is(read ? 200 : 403));
                mvc.perform(get(collection + "/" + UUID.randomUUID()).header("Authorization", jwt))
                        .andExpect(status().is(read ? 404 : 403));
                String body = collection.equals(SOURCES) ? "{\"name\":\"security test\",\"type\":\"OTHER\"}" : "{}";
                mvc.perform(post(collection).header("Authorization", jwt).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().is(write ? collection.equals(SOURCES) ? 201 : 400 : 403));
                for (String method : List.of("PATCH", "DELETE")) {
                    var request = method.equals("PATCH") ? patch(collection + "/" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON).content("{}") : delete(collection + "/" + UUID.randomUUID());
                    mvc.perform(request.header("Authorization", jwt)).andExpect(status().is(write ? 404 : 403));
                }
            }
        }
    }

    @Test
    void unsupportedPathsAndMethodsRemainClosedAndHealthDoesNotNeedRedis() throws Exception {
        String jwt = "Bearer " + token("ADMIN");
        for (String path : List.of(SOURCES + "/" + UUID.randomUUID() + "/inventory", "/api/v1/sources", "/api/v1/ecology/unknown")) {
            mvc.perform(get(path).header("Authorization", jwt)).andExpect(status().isForbidden());
        }
        mvc.perform(put(SOURCES + "/" + UUID.randomUUID()).header("Authorization", jwt)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}

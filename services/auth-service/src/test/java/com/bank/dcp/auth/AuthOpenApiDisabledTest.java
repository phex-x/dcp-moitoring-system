package com.bank.dcp.auth;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = "API_DOCS_ENABLED=false")
class AuthOpenApiDisabledTest extends AbstractAuthOpenApiTest {
    @Autowired MockMvc mvc;
    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;

    @Test
    void hidesSpecificationsAndSwaggerResourcesWhenDisabled() throws Exception {
        String login = mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/auth/login")
                .contentType("application/json")
                .content("{\"username\":\"swagger-admin\",\"password\":\"Swagger-local-test-password\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token = json.readTree(login).path("accessToken").asText();
        for (String path : List.of("/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
                "/swagger-ui.html", "/swagger-ui/index.html", "/swagger-ui/swagger-ui-bundle.js",
                "/swagger-ui/swagger-initializer.js", "/webjars/swagger-ui/5.32.14/swagger-ui-bundle.js")) {
            mvc.perform(get(path)).andExpect(status().isUnauthorized());
            mvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }
}

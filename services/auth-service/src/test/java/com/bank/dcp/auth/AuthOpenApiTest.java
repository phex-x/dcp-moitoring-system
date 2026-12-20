package com.bank.dcp.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import java.util.HashSet;
import java.util.Set;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AuthOpenApiTest extends AbstractAuthOpenApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    @Test
    void documentsActualOperationsSchemasAndSecurityWithoutOpeningBusinessApi() throws Exception {
        var result = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn();
        JsonNode api = json.readTree(result.getResponse().getContentAsByteArray());
        try (var source = new ClassPathResource("openapi/auth-service.yaml").getInputStream()) {
            assertThat(api).isEqualTo(new ObjectMapper(new YAMLFactory()).readTree(source));
        }
        assertThat(api.path("openapi").asText()).isEqualTo("3.0.3");
        Set<String> implemented = new HashSet<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> {
            mapping.getPatternValues().stream().filter(path -> path.startsWith("/api/v1/"))
                    .forEach(path -> mapping.getMethodsCondition().getMethods().forEach(method ->
                            implemented.add(method.name().toLowerCase() + " " + path)));
        });
        Set<String> documented = new HashSet<>();
        Set<String> operationIds = new HashSet<>();
        api.path("paths").fields().forEachRemaining(path -> path.getValue().fields().forEachRemaining(operation -> {
            documented.add(operation.getKey() + " " + path.getKey());
            assertThat(operationIds.add(operation.getValue().path("operationId").asText())).isTrue();
        }));
        assertThat(documented).containsExactlyInAnyOrderElementsOf(implemented);
        verifyReferences(api, api);
        assertThat(api.at("/info/title").asText()).isEqualTo("Auth Service API");
        assertThat(api.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        int operations = 0;
        for (JsonNode path : api.get("paths")) operations += path.size();
        assertThat(operations).isEqualTo(14);
        for (String action : List.of("register", "login", "refresh")) {
            var operation = api.at("/paths/" + pointer("/api/v1/auth/" + action) + "/post");
            assertThat(operation.path("security").isMissingNode() || operation.path("security").isEmpty()).isTrue();
            assertThat(operation.at("/responses/429/headers/Retry-After").isMissingNode()).isFalse();
            assertThat(operation.path("summary").asText()).isNotBlank();
        }
        var users = api.at("/paths/" + pointer("/api/v1/users") + "/get");
        assertThat(users.at("/security/0/bearerAuth").isArray()).isTrue();
        assertThat(users.get("parameters").findValuesAsText("name")).containsExactlyInAnyOrder("search", "status", "page", "size", "sort");
        assertThat(api.at("/paths/" + pointer("/api/v1/auth/register") + "/post/responses/201/content/application~1json/schema/$ref").asText())
                .endsWith("UserResponse");
        assertThat(api.at("/paths/" + pointer("/api/v1/auth/logout") + "/post/responses/204/content").isMissingNode()).isTrue();
        assertThat(api.at("/components/schemas/RegisterRequest/properties/password/writeOnly").asBoolean()).isTrue();
        assertThat(api.at("/components/schemas/RegisterRequest/properties/password/minLength").asInt()).isEqualTo(12);
        assertThat(api.at("/components/schemas/RefreshRequest/properties/refreshToken/writeOnly").asBoolean()).isTrue();
        assertThat(api.at("/components/schemas/TokenResponse/properties/refreshToken/writeOnly").asBoolean()).isFalse();
        assertThat(api.at("/components/schemas/RegisterRequest/required").toString()).contains("username", "email", "password", "firstName", "lastName");
        assertThat(api.toString()).doesNotContain("HttpServletRequest", "\"Jwt\"");
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users")).andExpect(status().isUnauthorized());
        mvc.perform(post("/v3/api-docs")).andExpect(status().isUnauthorized());
    }

    @Test
    void servesYamlAndSwaggerHtmlAndAssetsAnonymously() throws Exception {
        var yaml = mvc.perform(get("/v3/api-docs.yaml")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Auth Service API")))
                .andReturn().getResponse().getContentAsByteArray();
        var document = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        var yamlTree = new ObjectMapper(new YAMLFactory()).readTree(yaml);
        var jsonTree = json.readTree(document);
        assertThat(yamlTree.path("paths")).isEqualTo(jsonTree.path("paths"));
        assertThat(yamlTree.path("components")).isEqualTo(jsonTree.path("components"));
        mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/swagger-ui/index.html"));
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Swagger UI")));
        mvc.perform(get("/swagger-ui/swagger-ui-bundle.js")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/swagger-ui.css")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui/swagger-initializer.js")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("configUrl: '/v3/api-docs/swagger-config'")));
        mvc.perform(get("/webjars/swagger-ui/5.32.14/swagger-ui-bundle.js")).andExpect(status().isUnauthorized());
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/v3/api-docs"));
    }

    private static void verifyReferences(JsonNode node, JsonNode root) {
        if (node.has("$ref")) {
            String ref = node.path("$ref").asText();
            assertThat(ref).startsWith("#/");
            assertThat(root.at(ref.substring(1)).isMissingNode()).as(ref).isFalse();
        }
        node.elements().forEachRemaining(child -> verifyReferences(child, root));
    }

    private static String pointer(String path) { return path.replace("/", "~1"); }
}

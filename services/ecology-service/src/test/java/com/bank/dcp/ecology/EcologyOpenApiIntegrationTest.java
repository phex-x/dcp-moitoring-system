package com.bank.dcp.ecology;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class EcologyOpenApiIntegrationTest extends AbstractEcologyIntegrationTest {
    @Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mappings;

    @Test
    void manualDocumentCoversExactlyTheImplementedCatalogAndHasResolvedReferences() throws Exception {
        var response = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn();
        JsonNode document = json.readTree(response.getResponse().getContentAsByteArray());
        assertThat(document.at("/info/title").asText()).isEqualTo("DCP Ecology API");
        assertThat(document.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        Set<String> operations = new HashSet<>();
        Set<String> ids = new HashSet<>();
        document.path("paths").properties().forEach(path -> path.getValue().properties().forEach(method -> {
            operations.add(method.getKey().toUpperCase() + " " + path.getKey());
            assertThat(ids.add(method.getValue().path("operationId").asText())).isTrue();
            assertThat(method.getValue().path("summary").asText()).isNotBlank();
        }));
        Set<String> actual = new HashSet<>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> mapping.getPatternValues().stream()
                .filter(path -> path.startsWith("/api/v1/ecology/"))
                .forEach(path -> mapping.getMethodsCondition().getMethods()
                        .forEach(method -> actual.add(method.name() + " " + path))));
        assertThat(operations).hasSize(10).isEqualTo(actual);
        assertThat(ids).doesNotContain("");
        validateReferences(document, document);
        mvc.perform(get("/api/v1/ecology/sources")).andExpect(status().isUnauthorized());
    }

    @Test
    void servesTheManualContractAndConnectsUiToItsLocalConfig() throws Exception {
        var yamlMapper = new ObjectMapper(new YAMLFactory());
        JsonNode manual;
        try (var input = new ClassPathResource("openapi/ecology-service.yaml").getInputStream()) {
            manual = yamlMapper.readTree(input);
        }
        assertThat(json.readTree(mvc.perform(get("/v3/api-docs")).andReturn().getResponse().getContentAsByteArray()))
                .isEqualTo(manual);
        assertThat(yamlMapper.readTree(mvc.perform(get("/v3/api-docs.yaml")).andReturn().getResponse().getContentAsByteArray()))
                .isEqualTo(manual);
        assertThat(manual.path("openapi").asText()).isEqualTo("3.0.3");
        mvc.perform(get("/swagger-ui.html")).andExpect(status().isFound())
                .andExpect(redirectedUrl("/swagger-ui/index.html"));
        var html = mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("/swagger-ui/swagger-initializer.js", "/swagger-ui/swagger-ui-bundle.js")
                .doesNotContain("https://", "http://");
        for (String asset : Set.of("swagger-ui.css", "swagger-ui-bundle.js", "swagger-ui-standalone-preset.js")) {
            mvc.perform(get("/swagger-ui/" + asset)).andExpect(status().isOk());
        }
        assertThat(mvc.perform(get("/swagger-ui/swagger-initializer.js")).andReturn().getResponse().getContentAsString())
                .contains("configUrl: \"/v3/api-docs/swagger-config\"", "queryConfigEnabled: false")
                .doesNotContain("petstore");
        mvc.perform(get("/v3/api-docs/swagger-config")).andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("/v3/api-docs"))
                .andExpect(jsonPath("$.validatorUrl").isEmpty());
    }

    private static void validateReferences(JsonNode node, JsonNode root) {
        if (node.isObject() && node.has("$ref")) {
            String ref = node.path("$ref").asText();
            assertThat(ref).startsWith("#/");
            assertThat(root.at(ref.substring(1)).isMissingNode()).as(ref).isFalse();
        }
        if (node.isContainerNode()) node.forEach(child -> validateReferences(child, root));
    }
}

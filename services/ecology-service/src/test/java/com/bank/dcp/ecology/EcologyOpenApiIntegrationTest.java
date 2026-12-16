package com.bank.dcp.ecology;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class EcologyOpenApiIntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired ApplicationContext context;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void startsWithoutDatabaseAndDocumentsOnlyImplementedApi() throws Exception {
        assertThat(context.containsBean("dataSource")).isFalse();
        var response = get("/v3/api-docs");
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode document = json.readTree(response.body());
        assertThat(document.at("/info/title").asText()).isEqualTo("DCP Ecology API");
        assertThat(document.at("/info/description").asText()).contains("Бизнес API пока не реализован");
        assertThat(document.get("paths").size()).isZero();
        var yaml = get("/v3/api-docs.yaml");
        assertThat(yaml.statusCode()).isEqualTo(200);
        assertThat(yaml.body()).contains("openapi:", "DCP Ecology API");
        var redirect = get("/swagger-ui.html");
        assertThat(redirect.statusCode()).isBetween(300, 399);
        var ui = get(redirect.headers().firstValue("Location").orElseThrow());
        assertThat(ui.statusCode()).isEqualTo(200);
        assertThat(ui.body()).contains("Swagger UI");
        assertThat(get("/swagger-ui/swagger-ui-bundle.js").statusCode()).isEqualTo(200);
        assertThat(get("/swagger-ui/swagger-initializer.js").body()).doesNotContain("petstore");
    }

    @Test
    void servesTheManualContractAndConnectsUiToItsLocalConfig() throws Exception {
        var yamlMapper = new ObjectMapper(new com.fasterxml.jackson.dataformat.yaml.YAMLFactory());
        JsonNode manual;
        try (var input = new org.springframework.core.io.ClassPathResource("openapi/ecology-service.yaml").getInputStream()) {
            manual = yamlMapper.readTree(input);
        }
        var mapper = new ObjectMapper();
        assertThat(mapper.readTree(get("/v3/api-docs").body())).isEqualTo(manual);
        assertThat(yamlMapper.readTree(get("/v3/api-docs.yaml").body())).isEqualTo(manual);
        assertThat(manual.path("openapi").asText()).isEqualTo("3.0.3");
        var html = get("/swagger-ui/index.html").body();
        assertThat(html).contains("/swagger-ui/swagger-initializer.js", "/swagger-ui/swagger-ui-bundle.js")
                .doesNotContain("https://", "http://");
        assertThat(get("/swagger-ui/swagger-initializer.js").body())
                .contains("configUrl: \"/v3/api-docs/swagger-config\"", "queryConfigEnabled: false")
                .doesNotContain("petstore");
        var config = mapper.readTree(get("/v3/api-docs/swagger-config").body());
        assertThat(config.get("validatorUrl").isNull()).isTrue();
        assertThat(config.path("operationsSorter").asText()).isEqualTo("alpha");
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port).resolve(path))
                .GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}

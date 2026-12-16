package com.bank.dcp.gateway.docs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayOpenApiIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final List<HttpServer> BACKENDS = new ArrayList<>();
    private static final List<AtomicReference<String>> REQUEST_PATHS = new ArrayList<>();
    private static final AtomicBoolean UNAVAILABLE = new AtomicBoolean();
    private static final List<String> SERVICES = List.of("auth-service", "monitoring-service", "ecology-service");
    static {
        try {
            for (String service : SERVICES) {
                var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                var path = new AtomicReference<String>();
                REQUEST_PATHS.add(path);
                server.createContext("/", exchange -> {
                    path.set(exchange.getRequestURI().getPath());
                    String body = UNAVAILABLE.get()
                            ? "{\"code\":\"DEPENDENCY_UNAVAILABLE\"}"
                            : "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"" + service
                                    + "\",\"version\":\"v1\"},\"paths\":{\"/api/v1/test\":{\"get\":{\"summary\":\"Проверка\"}}},"
                                    + "\"servers\":[{\"url\":\"http://private-backend:8081\"}],"
                                    + "\"components\":{\"schemas\":{\"Example\":{\"type\":\"object\"}}}}";
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(UNAVAILABLE.get() ? 503 : 200, bytes.length);
                    try (var output = exchange.getResponseBody()) { output.write(bytes); }
                });
                server.start();
                BACKENDS.add(server);
            }
        } catch (Exception exception) { throw new ExceptionInInitializerError(exception); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        for (int i = 0; i < SERVICES.size(); i++) {
            final int index = i;
            String property = SERVICES.get(i).replace("-service", "").toUpperCase() + "_SERVICE_URI";
            registry.add(property, () -> "http://127.0.0.1:" + BACKENDS.get(index).getAddress().getPort());
        }
    }

    @MockitoBean ReactiveJwtDecoder decoder;
    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @AfterAll
    static void stopBackends() { BACKENDS.forEach(server -> server.stop(0)); }

    @Test
    void servesOwnJsonYamlAndUiWithFourServiceChoices() throws Exception {
        var own = get("/v3/api-docs");
        assertThat(own.statusCode()).isEqualTo(200);
        JsonNode document = JSON.readTree(own.body());
        assertThat(document.at("/info/title").asText()).isEqualTo("DCP API Gateway");
        assertThat(document.get("paths").size()).isZero();
        var yaml = get("/v3/api-docs.yaml");
        assertThat(yaml.statusCode()).isEqualTo(200);
        assertThat(yaml.body()).contains("openapi:", "DCP API Gateway");

        var entry = get("/swagger-ui.html");
        assertThat(entry.statusCode()).isBetween(300, 399);
        String location = entry.headers().firstValue("Location").orElseThrow();
        assertThat(get(location).statusCode()).isEqualTo(200);
        assertThat(get(location).body()).contains("Swagger UI");
        for (String resource : List.of("swagger-ui.css", "swagger-ui-bundle.js", "swagger-initializer.js")) {
            var asset = get("/webjars/swagger-ui/" + resource);
            assertThat(asset.statusCode()).as(resource).isEqualTo(200);
        }
        JsonNode config = JSON.readTree(get("/v3/api-docs/swagger-config").body());
        assertThat(config.get("urls").findValuesAsText("name"))
                .containsExactlyInAnyOrder("api-gateway", "auth-service", "monitoring-service", "ecology-service");
        assertThat(config.toString()).doesNotContain("petstore");
    }

    @Test
    void proxiesEachConfiguredServiceAndOnlyReplacesServers() throws Exception {
        for (int i = 0; i < SERVICES.size(); i++) {
            String service = SERVICES.get(i);
            var response = get("/v3/api-docs/" + service);
            assertThat(response.statusCode()).as(service).isEqualTo(200);
            JsonNode document = JSON.readTree(response.body());
            assertThat(document.at("/info/title").asText()).isEqualTo(service);
            assertThat(document.at("/servers/0/url").asText()).isEqualTo("/");
            assertThat(document.get("servers").size()).isEqualTo(1);
            assertThat(document.at("/paths/~1api~1v1~1test/get/summary").asText()).isEqualTo("Проверка");
            assertThat(document.at("/components/schemas/Example/type").asText()).isEqualTo("object");
            assertThat(REQUEST_PATHS.get(i).get()).isEqualTo("/v3/api-docs");
        }
    }

    @Test
    void preservesUpstreamFailuresAndBusinessAuthentication() throws Exception {
        UNAVAILABLE.set(true);
        try {
            var response = get("/v3/api-docs/ecology-service");
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(JSON.readTree(response.body()).has("servers")).isFalse();
        } finally { UNAVAILABLE.set(false); }
        assertThat(get("/api/v1/servers").statusCode()).isEqualTo(401);
        assertThat(get("/api/v1/auth/me").statusCode()).isEqualTo(401);
        var post = http.send(HttpRequest.newBuilder(uri("/v3/api-docs/auth-service"))
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(post.statusCode()).isEqualTo(401);
    }

    @Test
    void servesTheManualContractAndConnectsUiToItsLocalConfig() throws Exception {
        var yamlMapper = new ObjectMapper(new com.fasterxml.jackson.dataformat.yaml.YAMLFactory());
        JsonNode manual;
        try (var input = new org.springframework.core.io.ClassPathResource("openapi/api-gateway.yaml").getInputStream()) {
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

    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port).resolve(path); }
    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }
}

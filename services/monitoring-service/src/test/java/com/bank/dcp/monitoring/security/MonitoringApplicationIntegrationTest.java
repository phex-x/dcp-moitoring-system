package com.bank.dcp.monitoring.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.*;

@Testcontainers
@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MonitoringApplicationIntegrationTest {
    @Container
    static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("monitoring_db");
    private static final KeyPair KEYS;
    private static final Path PUBLIC_KEY;
    static {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KEYS = generator.generateKeyPair();
            PUBLIC_KEY = Files.createTempFile("monitoring-test-public-", ".pem");
            Files.writeString(PUBLIC_KEY, "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(KEYS.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n");
            PUBLIC_KEY.toFile().deleteOnExit();
        } catch (Exception exception) { throw new ExceptionInInitializerError(exception); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", DATABASE::getJdbcUrl);
        registry.add("spring.datasource.username", DATABASE::getUsername);
        registry.add("spring.datasource.password", DATABASE::getPassword);
        registry.add("auth.jwt.public-key-location", () -> PUBLIC_KEY.toUri().toString());
    }

    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate jdbc;

    @Test
    void migratesAndStartsFullApplicationWithSecuredRealHttpEndpoints() throws Exception {
        var health = http.getForEntity("/actuator/health", Map.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).containsEntry("status", "UP");
        assertThat(jdbc.queryForObject("select count(*) from databasechangelog", Integer.class)).isPositive();
        assertThat(jdbc.queryForObject("select count(*) from data_centers", Integer.class)).isZero();
        var anonymous = http.getForEntity("/api/v1/data-centers", Map.class);
        assertThat(anonymous.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(anonymous.getBody()).containsEntry("code", "AUTHENTICATION_ERROR");
        var headers = new HttpHeaders();
        headers.setBearerAuth(accessToken());
        var authorized = http.exchange("/api/v1/data-centers", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(authorized.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(authorized.getBody().get("content")).isEqualTo(List.of());
    }

    @Autowired com.fasterxml.jackson.databind.ObjectMapper json;
    @Autowired
    @org.springframework.beans.factory.annotation.Qualifier("requestMappingHandlerMapping")
    org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping mappings;

    @Test
    void swaggerDocumentsRealOperationsSchemasAndPublicResources() throws Exception {
        var response = http.getForEntity("/v3/api-docs", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var document = json.readTree(response.getBody());
        var yamlParser = new com.fasterxml.jackson.databind.ObjectMapper(new com.fasterxml.jackson.dataformat.yaml.YAMLFactory());
        try (var source = new org.springframework.core.io.ClassPathResource("openapi/monitoring-service.yaml").getInputStream()) {
            assertThat(document).isEqualTo(yamlParser.readTree(source));
        }
        assertThat(document).isEqualTo(yamlParser.readTree(http.getForObject("/v3/api-docs.yaml", String.class)));
        assertThat(document.path("openapi").asText()).isEqualTo("3.0.3");
        assertThat(document.at("/servers/0/url").asText()).isEqualTo("/");
        var publishedOperations = new java.util.HashSet<String>();
        var operationIds = new java.util.HashSet<String>();
        document.path("paths").properties().forEach(path -> path.getValue().properties().forEach(method -> {
            publishedOperations.add(method.getKey().toUpperCase(java.util.Locale.ROOT) + " " + path.getKey());
            String operationId = method.getValue().path("operationId").asText();
            assertThat(operationId).isNotBlank();
            assertThat(operationIds.add(operationId)).as("Уникальный operationId %s", operationId).isTrue();
        }));
        var actualOperations = new java.util.HashSet<String>();
        mappings.getHandlerMethods().forEach((mapping, handler) -> mapping.getPatternValues().stream()
                .filter(path -> path.startsWith("/api/v1/"))
                .forEach(path -> mapping.getMethodsCondition().getMethods()
                        .forEach(method -> actualOperations.add(method.name() + " " + path))));
        assertThat(publishedOperations).containsExactlyInAnyOrderElementsOf(actualOperations);
        assertReferencesResolve(document, document);
        assertThat(document.at("/info/title").asText()).isEqualTo("Monitoring Service API");
        assertThat(document.at("/components/securitySchemes/bearerAuth/scheme").asText()).isEqualTo("bearer");
        assertThat(document.at("/security/0/bearerAuth").isArray()).isTrue();
        var paths = document.path("paths");
        int operations = 0;
        for (var path : paths) {
            for (var method : List.of("get", "post", "patch", "delete")) {
                var operation = path.path(method);
                if (operation.isMissingNode()) continue;
                operations++;
                assertThat(operation.path("summary").asText()).isNotBlank();
                assertThat(operation.path("description").asText()).contains("Роли:");
                assertThat(operation.at("/responses/401/content/application~1problem+json/schema/$ref").asText())
                        .endsWith("MonitoringSecurityProblem");
                if (method.equals("get")) assertThat(operation.has("requestBody")).isFalse();
            }
        }
        assertThat(operations).isEqualTo(34);
        var list = paths.path("/api/v1/measurements").path("get");
        var names = new java.util.ArrayList<String>();
        list.path("parameters").forEach(parameter -> names.add(parameter.path("name").asText()));
        assertThat(names).contains("page", "size", "sort", "from", "to", "minPower", "maxPower", "qualityStatus", "serverId");
        assertThat(names).doesNotContain("pageable", "filter");
        var aggregate = paths.path("/api/v1/measurements/aggregate").path("get");
        assertThat(aggregate.path("parameters").toString()).doesNotContain("pageable", "\"page\"", "\"size\"", "\"sort\"");
        assertThat(aggregate.at("/responses/200/content/application~1json/schema/$ref").asText())
                .endsWith("MeasurementAggregateResponse");
        assertThat(aggregate.at("/responses").has("404")).isFalse();
        for (String endpoint : List.of("/api/v1/measurements", "/api/v1/measurements/bulk")) {
            assertThat(paths.path(endpoint).at("/post/parameters").toString()).contains("Idempotency-Key");
        }
        assertThat(paths.path("/api/v1/sources/{id}/sync").at("/post/responses").has("409")).isTrue();
        var schemas = document.at("/components/schemas");
        assertThat(schemas.at("/EnergyMeasurementRequest/required").toString()).contains("serverId", "sourceId", "powerW", "qualityStatus");
        assertThat(schemas.at("/EnergyMeasurementRequest/properties/powerW/description").asText()).contains("W");
        assertThat(schemas.at("/EnergyMeasurementRequest/properties/powerW/minimum").decimalValue()).isEqualByComparingTo("0");
        assertThat(paths.path("/api/v1/measurements").at("/post/responses/201/content/application~1json/schema/$ref").asText())
                .endsWith("EnergyMeasurementResponse");
        assertThat(paths.path("/api/v1/data-centers/{id}").at("/delete/responses/204").has("content")).isFalse();
        assertThat(http.getForEntity("/v3/api-docs.yaml", String.class).getBody()).contains("openapi:", "Monitoring Service API");
        var redirect = java.net.http.HttpClient.newHttpClient().send(
                java.net.http.HttpRequest.newBuilder(java.net.URI.create(http.getRootUri() + "/swagger-ui.html")).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(redirect.statusCode()).isEqualTo(302);
        assertThat(redirect.headers().firstValue("Location")).contains("/swagger-ui/index.html");
        assertThat(http.getForEntity("/swagger-ui/index.html", String.class).getBody()).contains("Swagger UI");
        assertThat(http.getForEntity("/swagger-ui/swagger-ui-bundle.js", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        for (String asset : List.of("swagger-ui.css", "swagger-ui-bundle.js", "swagger-ui-standalone-preset.js")) {
            assertThat(http.getForEntity("/swagger-ui/" + asset, String.class).getStatusCode()).isEqualTo(HttpStatus.OK);
        }
        String initializer = http.getForObject("/swagger-ui/swagger-initializer.js", String.class);
        assertThat(initializer).contains("configUrl: \"/v3/api-docs/swagger-config\"", "SwaggerUIBundle", "queryConfigEnabled: false")
                .doesNotContain("petstore");
        var config = json.readTree(http.getForObject("/v3/api-docs/swagger-config", String.class));
        assertThat(config.path("url").asText()).isEqualTo("/v3/api-docs");
        assertThat(config.path("validatorUrl").isNull()).isTrue();
        var postDocumentation = http.postForEntity("/v3/api-docs", null, String.class);
        assertThat(postDocumentation.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(http.getForEntity("/api/v1/data-centers", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    private static void assertReferencesResolve(com.fasterxml.jackson.databind.JsonNode root,
                                                com.fasterxml.jackson.databind.JsonNode node) {
        if (node.isObject() && node.has("$ref")) {
            String reference = node.path("$ref").asText();
            assertThat(reference).startsWith("#/components/");
            assertThat(root.at(reference.substring(1)).isMissingNode()).as(reference).isFalse();
        }
        node.forEach(child -> assertReferencesResolve(root, child));
    }

    static String accessToken() throws Exception {
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), new JWTClaimsSet.Builder()
                .subject("00000000-0000-0000-0000-000000000001").issuer("dcp-auth").audience("dcp-api")
                .issueTime(Date.from(Instant.now())).expirationTime(Date.from(Instant.now().plusSeconds(900)))
                .claim("roles", List.of("ADMIN")).build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
        return jwt.serialize();
    }
}

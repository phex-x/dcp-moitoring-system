package com.bank.dcp.gateway.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.assertj.core.api.Assertions.*;

@org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayApplicationIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpServer DOWNSTREAM;
    private static final HttpServer ECOLOGY_DOWNSTREAM;
    private static final KeyPair KEYS;
    private static final Path PUBLIC_KEY;
    private static final int MANAGEMENT_PORT;
    static {
        try {
            try (var socket = new java.net.ServerSocket(0)) {
                MANAGEMENT_PORT = socket.getLocalPort();
            }
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KEYS = generator.generateKeyPair();
            PUBLIC_KEY = Files.createTempFile("gateway-test-public-", ".pem");
            Files.writeString(PUBLIC_KEY, "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(KEYS.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n");
            PUBLIC_KEY.toFile().deleteOnExit();
            DOWNSTREAM = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            DOWNSTREAM.createContext("/", exchange -> {
                byte[] body = JSON.writeValueAsBytes(exchange.getRequestHeaders());
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                // Auth's CorsFilter adds this header to actual requests from the allowed frontend.
                if (exchange.getRequestURI().getPath().equals("/api/v1/auth/login")
                        && "http://localhost:5173".equals(exchange.getRequestHeaders().getFirst("Origin"))) {
                    exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "http://localhost:5173");
                }
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            DOWNSTREAM.start();
            ECOLOGY_DOWNSTREAM = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            ECOLOGY_DOWNSTREAM.createContext("/", exchange -> {
                byte[] body = JSON.writeValueAsBytes(java.util.Map.of("backend", "ecology",
                        "path", exchange.getRequestURI().toString()));
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var output = exchange.getResponseBody()) { output.write(body); }
            });
            ECOLOGY_DOWNSTREAM.start();
        } catch (Exception exception) { throw new ExceptionInInitializerError(exception); }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("management.server.port", () -> MANAGEMENT_PORT);
        registry.add("dcp.prometheus.enabled", () -> true);
        registry.add("auth.jwt.public-key-location", () -> PUBLIC_KEY.toUri().toString());
        registry.add("AUTH_SERVICE_URI", () -> "http://127.0.0.1:" + DOWNSTREAM.getAddress().getPort());
        registry.add("MONITORING_SERVICE_URI", () -> "http://127.0.0.1:" + DOWNSTREAM.getAddress().getPort());
        registry.add("ECOLOGY_SERVICE_URI", () -> "http://127.0.0.1:" + ECOLOGY_DOWNSTREAM.getAddress().getPort());
        registry.add("FRONTEND_ORIGIN", () -> "http://localhost:5173");
    }

    @LocalServerPort int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @AfterAll
    static void stopDownstream() { DOWNSTREAM.stop(0); ECOLOGY_DOWNSTREAM.stop(0); }

    @Test
    void realGatewayRoutesBearerAndReplacesSpoofedHeaders() throws Exception {
        String token = token("ADMIN");
        var response = send(HttpRequest.newBuilder(uri("/api/v1/servers"))
                .header("Authorization", "Bearer " + token)
                .header("X-User-Id", "spoof").header("X-User-Roles", "ADMIN")
                .header("X-Auth-Client-IP", "203.0.113.1").header("X-Forwarded-For", "203.0.113.2")
                .header("X-Request-Id", "forged").header("X-Correlation-Id", "correlation-1").GET());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode headers = JSON.readTree(response.body());
        assertThat(header(headers, "Authorization")).isEqualTo("Bearer " + token);
        assertThat(header(headers, "X-User-Id")).isNull();
        assertThat(header(headers, "X-User-Roles")).isNull();
        assertThat(header(headers, "X-Auth-Client-IP")).isEqualTo("127.0.0.1");
        assertThat(headers.toString()).doesNotContain("203.0.113");
        assertThat(header(headers, "X-Correlation-Id")).isEqualTo("correlation-1");
        assertThat(header(headers, "X-Request-Id")).isEqualTo(response.headers().firstValue("X-Request-Id").orElseThrow())
                .isEqualTo("forged");
    }

    @Test
    void correlationMatchesSecurityProblemsAndNormalizesInvalidHeader() throws Exception {
        var response = send(HttpRequest.newBuilder(uri("/api/v1/servers"))
                .header("X-Request-Id", "bad value").GET());
        assertThat(response.statusCode()).isEqualTo(401);
        String id = response.headers().firstValue("X-Request-Id").orElseThrow();
        assertThat(java.util.UUID.fromString(id)).isNotNull();
        assertThat(JSON.readTree(response.body()).path("traceId").asText()).isEqualTo(id);
        var valid = send(HttpRequest.newBuilder(uri("/api/v1/servers"))
                .header("X-Request-Id", "demo:request-1").GET());
        assertThat(valid.headers().firstValue("X-Request-Id")).contains("demo:request-1");
        assertThat(JSON.readTree(valid.body()).path("traceId").asText()).isEqualTo("demo:request-1");
    }

    @Test
    void frameworkErrorsIncludeTheRequestId() throws Exception {
        var response = send(HttpRequest.newBuilder(uri("/swagger-ui/unknown.js"))
                .header("X-Request-Id", "framework-error").header("Accept", "application/json").GET());
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("X-Request-Id")).contains("framework-error");
        assertThat(JSON.readTree(response.body()).path("traceId").asText()).isEqualTo("framework-error");
    }

    @Test
    void prometheusIsAccessibleOnManagementPortOnly() throws Exception {
        var scrape = send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + MANAGEMENT_PORT
                + "/actuator/prometheus")).GET());
        assertThat(scrape.statusCode()).isEqualTo(200);
        assertThat(scrape.body()).contains("jvm_memory_used_bytes");
        var response = send(HttpRequest.newBuilder(uri("/actuator/prometheus")).GET());
        assertThat(response.statusCode()).isEqualTo(401);
        var authenticated = send(HttpRequest.newBuilder(uri("/actuator/prometheus"))
                .header("Authorization", "Bearer " + token("ADMIN")).GET());
        assertThat(authenticated.statusCode()).isEqualTo(403);
    }

    @Test
    void realGatewayAllowsFrontendPreflightAndRejectsOtherOrigins() throws Exception {
        var allowed = send(HttpRequest.newBuilder(uri("/api/v1/servers"))
                .header("Origin", "http://localhost:5173").header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Authorization,Content-Type,Idempotency-Key")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()));
        assertThat(allowed.statusCode()).isEqualTo(200);
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Origin")).contains("http://localhost:5173");
        assertThat(allowed.headers().firstValue("Access-Control-Allow-Headers").orElseThrow().toLowerCase(java.util.Locale.ROOT))
                .contains("idempotency-key");
        var rejected = send(HttpRequest.newBuilder(uri("/api/v1/servers"))
                .header("Origin", "https://untrusted.invalid").header("Access-Control-Request-Method", "POST")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody()));
        assertThat(rejected.statusCode()).isEqualTo(403);
    }

    @Test
    void realGatewayEnforcesAuthenticationAndRoutesPublicAuth() throws Exception {
        assertThat(send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .POST(HttpRequest.BodyPublishers.ofString("{}"))).statusCode()).isEqualTo(200);
        var anonymous = send(HttpRequest.newBuilder(uri("/api/v1/servers")).GET());
        assertThat(anonymous.statusCode()).isEqualTo(401);
        assertThat(JSON.readTree(anonymous.body()).get("code").asText()).isEqualTo("AUTHENTICATION_ERROR");
        var user = send(HttpRequest.newBuilder(uri("/api/v1/servers"))
                .header("Authorization", "Bearer " + token("USER")).GET());
        assertThat(user.statusCode()).isEqualTo(403);
    }

    @Test
    void realGatewayForwardsImportIdempotencyKey() throws Exception {
        var response = send(HttpRequest.newBuilder(uri("/api/v1/measurements"))
                .header("Authorization", "Bearer " + token("ADMIN"))
                .header("Idempotency-Key", "measurement-import-1")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(header(JSON.readTree(response.body()), "Idempotency-Key")).isEqualTo("measurement-import-1");
    }

    @Test
    void ecologyNamespaceRoutesToItsOwnBackendAndLeavesMonitoringSourcesUnchanged() throws Exception {
        String path = "/api/v1/ecology/data-objects?includeInactive=true&size=7";
        var catalog = send(HttpRequest.newBuilder(uri(path))
                .header("Authorization", "Bearer " + token("DATA_STEWARD")).GET());
        assertThat(catalog.statusCode()).isEqualTo(200);
        JsonNode body = JSON.readTree(catalog.body());
        assertThat(body.path("backend").asText()).isEqualTo("ecology");
        assertThat(body.path("path").asText()).isEqualTo(path);
        var monitoring = send(HttpRequest.newBuilder(uri("/api/v1/sources"))
                .header("Authorization", "Bearer " + token("STORAGE_ADMIN")).GET());
        assertThat(monitoring.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(monitoring.body()).has("backend")).isFalse();
        var forbidden = send(HttpRequest.newBuilder(uri("/api/v1/ecology/sources"))
                .header("Authorization", "Bearer " + token("STORAGE_ADMIN")).GET());
        assertThat(forbidden.statusCode()).isEqualTo(403);
    }

    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }

    @Test
    void actualAuthCorsResponseContainsOneAllowedOrigin() throws Exception {
        var response = send(HttpRequest.newBuilder(uri("/api/v1/auth/login"))
                .header("Origin", "http://localhost:5173")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}")));
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues("Access-Control-Allow-Origin"))
                .containsExactly("http://localhost:5173");
    }
    private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }
    private static String header(JsonNode headers, String name) {
        var fields = headers.fields();
        while (fields.hasNext()) {
            var entry = fields.next();
            if (entry.getKey().equalsIgnoreCase(name)) return entry.getValue().get(0).asText();
        }
        return null;
    }
    private static String token(String role) throws Exception {
        var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), new JWTClaimsSet.Builder()
                .subject("00000000-0000-0000-0000-000000000001").issuer("dcp-auth").audience("dcp-api")
                .issueTime(Date.from(Instant.now())).expirationTime(Date.from(Instant.now().plusSeconds(900)))
                .claim("roles", List.of(role)).build());
        jwt.sign(new RSASSASigner((RSAPrivateKey) KEYS.getPrivate()));
        return jwt.serialize();
    }
}

package com.bank.dcp.gateway.docs;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "API_DOCS_ENABLED=false")
class GatewayOpenApiDisabledTest {
    @MockitoBean ReactiveJwtDecoder decoder;
    @LocalServerPort int port;
    @Autowired ApplicationContext context;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void disabledDocsCannotBeReadWithAValidJwtOrVersionedAssetUrl() throws Exception {
        org.mockito.Mockito.when(decoder.decode("docs-test")).thenReturn(reactor.core.publisher.Mono.just(
                org.springframework.security.oauth2.jwt.Jwt.withTokenValue("docs-test")
                        .header("alg", "RS256").subject("admin").claim("roles", List.of("ADMIN")).build()));
        for (String path : List.of("/swagger-ui/index.html", "/swagger-ui/swagger-initializer.js",
                "/webjars/swagger-ui/5.32.14/swagger-ui-bundle.js", "/v3/api-docs", "/v3/api-docs.yaml",
                "/v3/api-docs/swagger-config", "/v3/api-docs/auth-service")) {
            var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .header("Authorization", "Bearer docs-test").GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(403);
        }
    }

    @Test
    void disablingDocumentationRemovesProxyAndBlocksUiSpecsAndResources() throws Exception {
        assertThat(context.containsBean("openApiRoutes")).isFalse();
        for (String path : List.of("/swagger-ui.html", "/webjars/swagger-ui/index.html",
                "/webjars/swagger-ui/swagger-ui-bundle.js", "/v3/api-docs", "/v3/api-docs.yaml",
                "/v3/api-docs/swagger-config", "/v3/api-docs/auth-service",
                "/v3/api-docs/monitoring-service", "/v3/api-docs/ecology-service")) {
            var response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(401);
        }
    }
}

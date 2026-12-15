package com.bank.dcp.monitoring.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "API_DOCS_ENABLED=false")
class MonitoringDocumentationDisabledTest {
    @Container
    static final PostgreSQLContainer<?> DATABASE = MonitoringApplicationIntegrationTest.DATABASE;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        MonitoringApplicationIntegrationTest.properties(registry);
    }

    @Autowired TestRestTemplate http;

    @Test
    void disablesSpecUiConfigurationAndStaticResources() {
        for (String path : new String[]{"/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/swagger-config",
                "/swagger-ui.html", "/swagger-ui/index.html", "/swagger-ui/swagger-ui-bundle.js"}) {
            assertThat(http.getForEntity(path, String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(http.getForEntity("/api/v1/data-centers", String.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }
}

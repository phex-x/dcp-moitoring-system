package com.bank.dcp.auth.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@ConditionalOnProperty(name = "docs.enabled", havingValue = "true", matchIfMissing = true)
public class AuthDocumentationController {
    private final String yaml;
    private final JsonNode document;

    public AuthDocumentationController() throws IOException {
        yaml = new ClassPathResource("openapi/auth-service.yaml").getContentAsString(StandardCharsets.UTF_8);
        document = new ObjectMapper(new YAMLFactory()).readTree(yaml);
        if (document == null || !document.has("openapi") || !document.has("paths")) {
            throw new IllegalStateException("Некорректный ручной документ openapi/auth-service.yaml");
        }
    }

    @GetMapping(value = "/v3/api-docs", produces = "application/json")
    public JsonNode document() { return document; }

    @GetMapping(value = "/v3/api-docs.yaml", produces = "application/yaml")
    public String yaml() { return yaml; }

    @GetMapping("/v3/api-docs/swagger-config")
    public Map<String, Object> config() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("url", "/v3/api-docs");
        config.put("validatorUrl", null);
        config.put("operationsSorter", "alpha");
        config.put("tagsSorter", "alpha");
        return config;
    }

    @GetMapping("/swagger-ui.html")
    public ResponseEntity<Void> entry() {
        return ResponseEntity.status(HttpStatus.FOUND).header("Location", "/swagger-ui/index.html").build();
    }

    @GetMapping(value = "/swagger-ui/index.html", produces = "text/html")
    public String index() throws IOException {
        return new ClassPathResource("openapi/swagger-ui.html").getContentAsString(StandardCharsets.UTF_8);
    }

    @GetMapping(value = "/swagger-ui/swagger-initializer.js", produces = "application/javascript")
    public String initializer() {
        return "window.onload = function () { window.ui = SwaggerUIBundle({"
                + "configUrl: '/v3/api-docs/swagger-config', dom_id: '#swagger-ui',"
                + "deepLinking: true, presets: [SwaggerUIBundle.presets.apis], layout: 'BaseLayout' }); };";
    }
}

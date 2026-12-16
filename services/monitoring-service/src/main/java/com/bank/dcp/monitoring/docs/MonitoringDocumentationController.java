package com.bank.dcp.monitoring.docs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseBody;

/** Публикует ручной контракт и локальный Swagger UI без анализа Java-кода. */
@Controller
@ConditionalOnProperty(name = "docs.enabled", havingValue = "true", matchIfMissing = true)
public class MonitoringDocumentationController {
    private static final Set<String> UI_ASSETS = Set.of(
            "swagger-ui.css", "swagger-ui-bundle.js", "swagger-ui-standalone-preset.js");
    private final String yaml;
    private final JsonNode document;
    private final String uiResourcePath;

    public MonitoringDocumentationController() throws IOException {
        var contract = new ClassPathResource("openapi/monitoring-service.yaml");
        yaml = contract.getContentAsString(StandardCharsets.UTF_8);
        document = new ObjectMapper(new YAMLFactory()).readTree(yaml);
        var properties = new Properties();
        try (var input = new ClassPathResource("META-INF/maven/org.webjars/swagger-ui/pom.properties").getInputStream()) {
            properties.load(input);
        }
        uiResourcePath = "META-INF/resources/webjars/swagger-ui/" + properties.getProperty("version") + "/";
    }

    @GetMapping(value = "/v3/api-docs", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public JsonNode document() {
        return document;
    }

    @GetMapping(value = "/v3/api-docs.yaml", produces = "application/yaml")
    @ResponseBody
    public String yaml() {
        return yaml;
    }

    @GetMapping(value = "/v3/api-docs/swagger-config", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public Map<String, Object> configuration() {
        var configuration = new LinkedHashMap<String, Object>();
        configuration.put("url", "/v3/api-docs");
        configuration.put("validatorUrl", null);
        configuration.put("operationsSorter", "alpha");
        configuration.put("tagsSorter", "alpha");
        return configuration;
    }

    @GetMapping("/swagger-ui.html")
    public ResponseEntity<Void> entry() {
        return ResponseEntity.status(302).location(URI.create("/swagger-ui/index.html")).build();
    }

    @GetMapping(value = "/swagger-ui/index.html", produces = MediaType.TEXT_HTML_VALUE)
    @ResponseBody
    public String index() {
        return """
                <!doctype html>
                <html lang="ru">
                <head><meta charset="UTF-8"><title>Swagger UI — Monitoring</title>
                <link rel="stylesheet" href="./swagger-ui.css"></head>
                <body><div id="swagger-ui"></div>
                <script src="./swagger-ui-bundle.js"></script>
                <script src="./swagger-ui-standalone-preset.js"></script>
                <script src="./swagger-initializer.js"></script></body></html>
                """;
    }

    @GetMapping(value = "/swagger-ui/swagger-initializer.js", produces = "application/javascript")
    @ResponseBody
    public String initializer() {
        return """
                window.onload = function () {
                  window.ui = SwaggerUIBundle({
                    configUrl: "/v3/api-docs/swagger-config",
                    dom_id: "#swagger-ui",
                    presets: [SwaggerUIBundle.presets.apis, SwaggerUIStandalonePreset],
                    layout: "StandaloneLayout",
                    validatorUrl: null,
                    queryConfigEnabled: false
                  });
                };
                """;
    }

    @GetMapping("/swagger-ui/{asset}")
    @ResponseBody
    public ResponseEntity<Resource> asset(@PathVariable String asset) {
        if (!UI_ASSETS.contains(asset)) return ResponseEntity.notFound().build();
        Resource resource = new ClassPathResource(uiResourcePath + asset);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(
                asset.endsWith(".css") ? "text/css" : "application/javascript")).body(resource);
    }
}

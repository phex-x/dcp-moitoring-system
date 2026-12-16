package com.bank.dcp.gateway.docs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Публикует ручной YAML и локальный Swagger UI без анализа Java API. */
@RestController
@ConditionalOnProperty(name = "docs.enabled", havingValue = "true", matchIfMissing = true)
public class ManualOpenApiController {
    private static final Set<String> ASSETS = Set.of("swagger-ui.css", "swagger-ui-bundle.js",
            "swagger-ui-standalone-preset.js", "favicon-16x16.png", "favicon-32x32.png");
    private final JsonNode document;
    private final byte[] yaml;
    private final String assetRoot;

    public ManualOpenApiController() throws IOException {
        try (var input = new ClassPathResource("openapi/api-gateway.yaml").getInputStream()) {
            yaml = input.readAllBytes();
        }
        document = new ObjectMapper(new YAMLFactory()).readTree(yaml);
        if (!"3.0.3".equals(document.path("openapi").asText()) || !document.path("paths").isObject()) {
            throw new IllegalStateException("Некорректный ручной контракт OpenAPI");
        }
        var properties = new Properties();
        try (var input = new ClassPathResource("META-INF/maven/org.webjars/swagger-ui/pom.properties").getInputStream()) {
            properties.load(input);
        }
        assetRoot = "META-INF/resources/webjars/swagger-ui/" + properties.getProperty("version") + "/";
    }

    @GetMapping(value = "/v3/api-docs", produces = MediaType.APPLICATION_JSON_VALUE)
    public JsonNode document() { return document; }

    @GetMapping(value = "/v3/api-docs.yaml", produces = "application/yaml")
    public byte[] yaml() { return yaml; }

    @GetMapping(value = "/v3/api-docs/swagger-config", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> config() {
        var config = new LinkedHashMap<String, Object>();
        config.put("urls", List.of(
                Map.of("name", "api-gateway", "url", "/v3/api-docs"),
                Map.of("name", "auth-service", "url", "/v3/api-docs/auth-service"),
                Map.of("name", "monitoring-service", "url", "/v3/api-docs/monitoring-service"),
                Map.of("name", "ecology-service", "url", "/v3/api-docs/ecology-service")));
        config.put("urls.primaryName", "auth-service");
        config.put("validatorUrl", null);
        config.put("operationsSorter", "alpha");
        config.put("tagsSorter", "alpha");
        return config;
    }

    @GetMapping("/swagger-ui.html")
    public ResponseEntity<Void> redirect() {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/swagger-ui/index.html")).build();
    }

    @GetMapping(value = {"/swagger-ui/index.html", "/webjars/swagger-ui/index.html"}, produces = "text/html;charset=UTF-8")
    public Resource index() { return new ClassPathResource("openapi/swagger-ui.html"); }

    @GetMapping(value = {"/swagger-ui/swagger-initializer.js", "/webjars/swagger-ui/swagger-initializer.js"},
            produces = "application/javascript")
    public Resource initializer() { return new ClassPathResource("openapi/swagger-initializer.js"); }

    @GetMapping({"/swagger-ui/{asset}", "/webjars/swagger-ui/{asset}"})
    public ResponseEntity<Resource> asset(@PathVariable String asset) {
        if (!ASSETS.contains(asset)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        String type = asset.endsWith(".css") ? "text/css" : asset.endsWith(".js")
                ? "application/javascript" : "image/png";
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(type))
                .body(new ClassPathResource(assetRoot + asset));
    }
}

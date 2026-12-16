package com.bank.dcp.auth.openapi;

import java.io.IOException;
import java.util.Properties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Публикует только написанный вручную документ и локальные ресурсы Swagger UI. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "docs.enabled", havingValue = "true", matchIfMissing = true)
public class AuthOpenApiConfiguration implements WebMvcConfigurer {
    private final String uiVersion;

    public AuthOpenApiConfiguration() throws IOException {
        Properties metadata = new Properties();
        try (var source = new ClassPathResource("META-INF/maven/org.webjars/swagger-ui/pom.properties").getInputStream()) {
            metadata.load(source);
        }
        uiVersion = metadata.getProperty("version");
        if (uiVersion == null || uiVersion.isBlank()) {
            throw new IllegalStateException("Не определена версия Swagger UI");
        }
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/swagger-ui/**")
                .addResourceLocations("classpath:/META-INF/resources/webjars/swagger-ui/" + uiVersion + "/");
    }
}

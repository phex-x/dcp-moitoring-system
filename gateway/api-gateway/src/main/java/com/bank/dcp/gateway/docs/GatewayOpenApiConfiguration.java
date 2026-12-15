package com.bank.dcp.gateway.docs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.gateway.route.RouteLocator;
import org.springframework.cloud.gateway.route.builder.RouteLocatorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "springdoc.api-docs.enabled", havingValue = "true", matchIfMissing = true)
public class GatewayOpenApiConfiguration {
    @Bean
    OpenAPI gatewayOpenApi() {
        return new OpenAPI().info(new Info().title("DCP API Gateway").version("v1")
                .description("Единая точка входа: маршрутизация Auth и Monitoring, проверка JWT и ролей. "
                        + "Собственных бизнес-операций нет. Выберите сервис в списке Swagger UI. "
                        + "Запросы Try it out выполняются через Gateway; защищённые операции требуют Bearer JWT."))
                .paths(new Paths()).components(new Components());
    }

    @Bean
    RouteLocator openApiRoutes(RouteLocatorBuilder builder,
                               @Value("${AUTH_SERVICE_URI:http://localhost:8081}") String authUri,
                               @Value("${MONITORING_SERVICE_URI:http://localhost:8082}") String monitoringUri,
                               @Value("${ECOLOGY_SERVICE_URI:http://localhost:8083}") String ecologyUri) {
        var routes = builder.routes();
        addDocumentationRoute(routes, "auth-service", authUri);
        addDocumentationRoute(routes, "monitoring-service", monitoringUri);
        addDocumentationRoute(routes, "ecology-service", ecologyUri);
        return routes.build();
    }

    private void addDocumentationRoute(RouteLocatorBuilder.Builder routes, String service, String uri) {
        routes.route("openapi-" + service, route -> route
                .method(HttpMethod.GET).and().path("/v3/api-docs/" + service)
                .filters(filters -> filters.setPath("/v3/api-docs")
                        .modifyResponseBody(JsonNode.class, JsonNode.class, MediaType.APPLICATION_JSON_VALUE,
                                (exchange, document) -> {
                                    // Ошибку upstream сохраняем; меняем только адрес выполнения операций.
                                    if (document instanceof ObjectNode object
                                            && exchange.getResponse().getStatusCode() != null
                                            && exchange.getResponse().getStatusCode().is2xxSuccessful()) {
                                        object.putArray("servers").addObject().put("url", "/");
                                    }
                                    return Mono.justOrEmpty(document);
                                }))
                .uri(uri));
    }
}

package com.bank.dcp.monitoring.common;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

@Configuration
public class MonitoringOpenApiConfiguration {
    @Bean
    OpenAPI monitoringOpenApi() {
        Schema<?> applicationProblem = new ObjectSchema()
                .description("Ошибка приложения в формате ProblemDetail. При валидации fields содержит ошибки полей.")
                .addProperty("type", new StringSchema().example("about:blank"))
                .addProperty("title", new StringSchema())
                .addProperty("status", new IntegerSchema())
                .addProperty("detail", new StringSchema())
                .addProperty("instance", new StringSchema())
                .addProperty("code", new StringSchema())
                .addProperty("fields", new ObjectSchema().description("Ошибки полей: имя поля → сообщение").additionalProperties(true));
        Schema<?> securityProblem = new ObjectSchema()
                .description("Ошибка JWT/RBAC; поля detail и fields не используются.")
                .addProperty("type", new StringSchema().example("about:blank"))
                .addProperty("title", new StringSchema())
                .addProperty("status", new IntegerSchema())
                .addProperty("code", new StringSchema())
                .addProperty("message", new StringSchema())
                .addProperty("traceId", new StringSchema())
                .addProperty("timestamp", new StringSchema().format("date-time"))
                .addProperty("details", new io.swagger.v3.oas.models.media.ArraySchema().items(new ObjectSchema()));
        return new OpenAPI()
                .info(new Info().title("Monitoring Service API").version("v1")
                        .description("Инфраструктура ЦОД, источники, сбор и импорт измерений, панель мониторинга. "
                                + "Требуется access token RS256 JWT от auth-service. Роли указаны у операций."))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("bearer").bearerFormat("JWT"))
                        .addSchemas("MonitoringProblem", applicationProblem)
                        .addSchemas("MonitoringSecurityProblem", securityProblem))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }

    @Bean
    OperationCustomizer monitoringOperationDocumentation() {
        return (operation, handler) -> {
            String method = handler.getMethod().getName();
            String controller = handler.getBeanType().getSimpleName();
            if (!handler.getBeanType().getPackageName().startsWith("com.bank.dcp.monitoring")) return operation;
            // Контроллеры возвращают DTO через Jackson; без produces springdoc выводит */*.
            operation.getResponses().forEach((code, response) -> {
                if (code.startsWith("2") && response.getContent() != null
                        && response.getContent().containsKey("*/*")) {
                    var media = response.getContent().remove("*/*");
                    response.getContent().addMediaType("application/json", media);
                }
            });
            operation.getResponses().addApiResponse("401", error("AUTHENTICATION_ERROR — требуется действительный JWT", true));
            operation.getResponses().addApiResponse("403", error("AUTHORIZATION_ERROR — недостаточно прав", true));
            operation.getResponses().addApiResponse("400", error("VALIDATION_ERROR — неверные поля, параметры, период или сортировка", false));
            if (!Set.of("list", "series", "aggregate").contains(method)
                    && !(controller.equals("DataCenterController") && method.equals("create"))) {
                operation.getResponses().addApiResponse("404", error("NOT_FOUND — ресурс или связанная запись не найдены", false));
            }
            if (Set.of("create", "createBulk", "patch", "synchronize").contains(method)) {
                operation.getResponses().addApiResponse("409", error("RESOURCE_CONFLICT — конфликт данных, повтор ключа с другим телом или источник уже синхронизируется", false));
            }
            if (Set.of("patch", "deactivate", "synchronize").contains(method)) {
                operation.getResponses().addApiResponse("422", error("BUSINESS_RULE_VIOLATION — недопустимое состояние или переход статуса", false));
            }
            if (operation.getParameters() != null) operation.getParameters().forEach(parameter -> {
                switch (parameter.getName()) {
                    case "page" -> parameter.setDescription("Номер страницы, начиная с 0");
                    case "size" -> {
                        parameter.setDescription("Размер страницы: от 1 до 100");
                        parameter.getSchema().setMinimum(java.math.BigDecimal.ONE);
                        parameter.getSchema().setMaximum(java.math.BigDecimal.valueOf(100));
                    }
                    case "sort" -> parameter.setDescription(sortDescription(controller, method));
                    case "id", "dataCenterId", "sourceId", "serverId", "rackId" -> parameter.setDescription("UUID ресурса");
                    case "from" -> parameter.setDescription("Начало периода, ISO-8601 UTC");
                    case "to" -> parameter.setDescription("Конец периода, ISO-8601 UTC; не раньше from");
                    case "facilityEnergyKwh" -> parameter.setDescription("Энергия всего ЦОД, kWh; используется для расчёта PUE");
                    case "interval" -> parameter.setDescription("Интервал агрегации: HOUR или DAY");
                    default -> { }
                }
            });
            return operation;
        };
    }

    private static String sortDescription(String controller, String method) {
        return switch (controller) {
            case "DataCenterController" -> "Поле,asc|desc. Поля: code,name,location,status,createdAt. По умолчанию name,asc.";
            case "RackController" -> "Поле,asc|desc. Поля: code,name,status,createdAt. По умолчанию code,asc.";
            case "ServerController" -> "Поле,asc|desc. Поля: hostname,assetTag,status,installedAt,createdAt. По умолчанию hostname,asc.";
            case "MeasurementSourceController" -> "Поле,asc|desc. Поля: name,type,status,pollIntervalSec. По умолчанию name,asc.";
            case "MeasurementController" -> method.equals("series")
                    ? "Ряд всегда упорядочен по measuredAt,asc. Допустимые поля: measuredAt,powerW,energyIntervalKwh,cpuLoadPct,qualityStatus."
                    : "Поле,asc|desc. Поля: measuredAt,powerW,energyIntervalKwh,cpuLoadPct,qualityStatus,createdAt. По умолчанию measuredAt,asc.";
            case "CollectorJobController" -> "Поле,asc|desc. Поля: startedAt,finishedAt,status. По умолчанию startedAt,asc.";
            default -> "Поле,asc|desc";
        };
    }

    private static ApiResponse error(String description, boolean security) {
        return new ApiResponse().description(description).content(new Content().addMediaType("application/problem+json",
                new MediaType().schema(new Schema<>().$ref("#/components/schemas/" + (security ? "MonitoringSecurityProblem" : "MonitoringProblem")))));
    }
}

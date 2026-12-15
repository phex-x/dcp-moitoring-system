package com.bank.dcp.auth.openapi;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ArraySchema;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.IntegerSchema;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityScheme;
import java.util.List;
import java.util.Set;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AuthOpenApiConfiguration {
    @Bean
    OpenAPI authOpenApi() {
        return new OpenAPI()
                .info(new Info().title("Auth Service API").version("v1")
                        .description("Регистрация, аутентификация, управление пользователями и ролями, аудит. "
                                + "Защищённые операции используют Bearer JWT с подписью RS256. "
                                + "Роли назначаются администратором; публичная регистрация не выдаёт роли."))
                .components(new Components()
                        .addSecuritySchemes("bearerAuth", new SecurityScheme().type(SecurityScheme.Type.HTTP)
                                .scheme("bearer").bearerFormat("JWT")
                                .description("Access JWT с подписью RS256. Введите accessToken без префикса Bearer."))
                        .addSchemas("AuthProblem", problemSchema()));
    }

    @Bean
    OpenApiCustomizer authErrorResponses() {
        return api -> api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            var responses = operation.getResponses();
            responses.forEach((code, response) -> {
                if (code.startsWith("2")) {
                    response.setDescription(code.equals("204")
                            ? "Сессия завершена; тело ответа отсутствует"
                            : "Успешный ответ: " + operation.getSummary());
                }
            });
            boolean publicAuth = Set.of("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh").contains(path);
            boolean rateLimited = publicAuth || path.startsWith("/api/v1/users")
                    || path.equals("/api/v1/roles") || path.equals("/api/v1/audit/auth");
            if (!path.equals("/api/v1/roles") && !path.equals("/api/v1/auth/me")) {
                responses.addApiResponse("400", error("VALIDATION_ERROR — некорректное тело или параметры запроса"));
            }
            if (!path.equals("/api/v1/auth/register")) {
                responses.addApiResponse("401", error("AUTHENTICATION_ERROR — отсутствует или недействителен токен; для входа — неверные учётные данные"));
            }
            if (!publicAuth) {
                responses.addApiResponse("403", error("AUTHORIZATION_ERROR — недостаточно прав"));
            }
            if (path.startsWith("/api/v1/users/{id}")) {
                responses.addApiResponse("404", error("NOT_FOUND — пользователь не найден"));
            }
            if ((path.equals("/api/v1/users") && method.name().equals("POST"))
                    || path.equals("/api/v1/auth/register")
                    || (path.equals("/api/v1/users/{id}") && method.name().equals("PATCH"))
                    || path.endsWith("/{id}/roles")) {
                responses.addApiResponse("409", error("RESOURCE_CONFLICT — логин/email уже занят или роли повторяются"));
            }
            if (path.endsWith("/{id}/block") || path.endsWith("/{id}/roles")) {
                responses.addApiResponse("422", error("BUSINESS_RULE_VIOLATION — нельзя блокировать последнего активного ADMIN или удалять его роль"));
            }
            if (rateLimited) {
                responses.addApiResponse("429", error("RATE_LIMIT_EXCEEDED — превышено число запросов с IP за окно rate limit")
                        .addHeaderObject("Retry-After", new Header().description("Длительность окна rate limit в секундах")
                                .schema(new IntegerSchema().format("int64"))));
            }
            responses.addApiResponse("503", error("DEPENDENCY_UNAVAILABLE — недоступна БД или Redis rate limiter"));
            responses.addApiResponse("500", error("INTERNAL_ERROR — внутренняя ошибка сервиса"));
            if (responses.get("204") != null) {
                responses.get("204").setContent(null);
            }
        }));
    }

    private static ApiResponse error(String description) {
        return new ApiResponse().description(description).content(new Content().addMediaType("application/problem+json",
                new MediaType().schema(new Schema<>().$ref("#/components/schemas/AuthProblem"))));
    }

    private static Schema<?> problemSchema() {
        return new ObjectSchema().description("ProblemDetail. При валидации details содержит объект с ошибками полей; иначе пустой массив.")
                .addProperty("type", new StringSchema().example("about:blank"))
                .addProperty("title", new StringSchema().description("Название ошибки"))
                .addProperty("status", new IntegerSchema().description("HTTP-код ответа"))
                .addProperty("detail", new StringSchema().description("Описание ошибки"))
                .addProperty("instance", new StringSchema().description("Путь запроса"))
                .addProperty("code", new StringSchema().example("VALIDATION_ERROR"))
                .addProperty("message", new StringSchema().description("Сообщение об ошибке"))
                .addProperty("traceId", new StringSchema().description("Идентификатор запроса"))
                .addProperty("timestamp", new StringSchema().format("date-time"))
                .addProperty("details", new Schema<>().oneOf(List.of(
                        new ObjectSchema().additionalProperties(new StringSchema()),
                        new ArraySchema().items(new ObjectSchema()))));
    }
}

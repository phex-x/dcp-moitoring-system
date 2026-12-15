package com.bank.dcp.auth.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "Пользователь. Пароль никогда не возвращается.")
public record UserResponse(
        @Schema(description = "UUID ресурса") UUID id,
        @Schema(description = "Логин пользователя; при входе также допускается email", example = "operator") String username,
        @Schema(description = "Электронная почта пользователя", example = "operator@example.test") String email,
        @Schema(description = "Имя пользователя", example = "Иван") String firstName,
        @Schema(description = "Фамилия пользователя", example = "Иванов") String lastName,
                           @Schema(description = "Состояние учётной записи", allowableValues = {"ACTIVE", "BLOCKED"}) String status,
        @Schema(description = "Коды ролей: ADMIN, STORAGE_ADMIN, AUDITOR, DATA_STEWARD, USER") List<String> roles,
        @Schema(description = "Время создания, ISO-8601 UTC") Instant createdAt,
        @Schema(description = "Время последнего изменения, ISO-8601 UTC") Instant updatedAt,
                           @Schema(description = "Время последнего успешного входа, ISO-8601 UTC; null до первого входа", nullable = true) Instant lastLoginAt) { }

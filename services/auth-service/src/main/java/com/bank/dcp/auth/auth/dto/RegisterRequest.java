package com.bank.dcp.auth.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

@Schema(description = "Регистрация без назначения ролей. Неизвестные поля отклоняются.")
public record RegisterRequest(
        @NotBlank @Size(max = 64) @Pattern(regexp = "[A-Za-z0-9._-]+") @Schema(description = "Логин пользователя; при входе также допускается email", example = "operator") String username,
        @NotBlank @Email @Size(max = 254) @Schema(description = "Электронная почта пользователя", example = "operator@example.test") String email,
        @NotBlank @Size(min = 12, max = 128) @Schema(description = "Пароль; при регистрации и создании от 12 до 128 символов", format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) String password,
        @NotBlank @Size(max = 100) @Schema(description = "Имя пользователя", example = "Иван") String firstName,
        @NotBlank @Size(max = 100) @Schema(description = "Фамилия пользователя", example = "Иванов") String lastName) {
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void rejectUnknownField(String name, Object value) {
        throw new IllegalArgumentException("Unsupported registration field");
    }
}

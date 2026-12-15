package com.bank.dcp.auth.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Вход по логину или email и паролю.")
public record LoginRequest(@NotBlank @Size(max = 254) @Schema(description = "Логин пользователя; при входе также допускается email", example = "operator") String username,
                           @NotBlank @Size(min = 1, max = 128) @Schema(description = "Пароль пользователя, от 1 до 128 символов", format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) String password) { }

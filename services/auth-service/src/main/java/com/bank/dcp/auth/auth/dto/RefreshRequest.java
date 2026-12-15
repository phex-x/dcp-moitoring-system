package com.bank.dcp.auth.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Обмен одноразового refresh token на новую пару токенов.")
public record RefreshRequest(@NotBlank @Size(min = 32, max = 128) @Schema(description = "Непрозрачный refresh token. Передаётся в теле запроса; не является JWT", accessMode = Schema.AccessMode.WRITE_ONLY) String refreshToken) { }

package com.bank.dcp.auth.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Токены и сведения о пользователе.")
public record TokenResponse(
        @Schema(description = "Access JWT, подписанный RS256. Используйте в заголовке Authorization: Bearer <token>") String accessToken,
        @Schema(description = "Тип access token", example = "Bearer") String tokenType,
        @Schema(description = "Срок действия access token в секундах", example = "900") long expiresIn,
                            @Schema(description = "Непрозрачный refresh token. Передаётся в теле запроса; не является JWT") String refreshToken,
        @Schema(description = "Пользователь и роли на момент выдачи токенов") TokenUserResponse user) { }

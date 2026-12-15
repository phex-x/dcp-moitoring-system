package com.bank.dcp.auth.auth.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

@Schema(description = "Сведения о пользователе на момент выпуска токена.")
public record TokenUserResponse(
        @Schema(description = "UUID ресурса") UUID id,
        @Schema(description = "Логин пользователя; при входе также допускается email", example = "operator") String username,
        @Schema(description = "Коды ролей: ADMIN, STORAGE_ADMIN, AUDITOR, DATA_STEWARD, USER") List<String> roles) { }

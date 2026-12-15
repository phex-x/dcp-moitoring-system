package com.bank.dcp.auth.role.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Справочная роль доступа.")
public record RoleResponse(
        @Schema(description = "Уникальный код роли", example = "AUDITOR") String code,
        @Schema(description = "Название роли") String name,
        @Schema(description = "Описание роли") String description) { }

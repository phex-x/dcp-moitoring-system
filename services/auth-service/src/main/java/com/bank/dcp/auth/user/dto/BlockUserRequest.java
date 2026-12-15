package com.bank.dcp.auth.user.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

@Schema(description = "Необязательное тело запроса блокировки.")
public record BlockUserRequest(@Size(max = 500) @Schema(description = "Необязательная причина блокировки, до 500 символов", example = "Административная блокировка") String reason) { }

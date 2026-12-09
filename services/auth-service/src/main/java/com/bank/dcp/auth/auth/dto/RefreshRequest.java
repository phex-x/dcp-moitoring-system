package com.bank.dcp.auth.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RefreshRequest(@NotBlank @Size(min = 32, max = 128) String refreshToken) { }

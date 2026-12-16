package com.bank.dcp.auth.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(@NotBlank @Size(max = 254) String username,
                           @NotBlank @Size(min = 1, max = 128) String password) { }

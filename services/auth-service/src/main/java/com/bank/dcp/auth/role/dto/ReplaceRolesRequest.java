package com.bank.dcp.auth.role.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

public record ReplaceRolesRequest(@NotEmpty List<@NotBlank String> roles) { }

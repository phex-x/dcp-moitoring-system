package com.bank.dcp.auth.user.dto;

import jakarta.validation.constraints.Size;

public record BlockUserRequest(@Size(max = 500) String reason) { }

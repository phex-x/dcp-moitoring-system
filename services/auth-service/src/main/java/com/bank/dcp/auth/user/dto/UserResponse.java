package com.bank.dcp.auth.user.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record UserResponse(
        UUID id,
        String username,
        String email,
        String firstName,
        String lastName,
        String status,
        List<String> roles,
        Instant createdAt,
        Instant updatedAt,
        Instant lastLoginAt) { }

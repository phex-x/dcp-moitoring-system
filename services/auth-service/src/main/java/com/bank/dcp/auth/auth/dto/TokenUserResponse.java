package com.bank.dcp.auth.auth.dto;

import java.util.List;
import java.util.UUID;

public record TokenUserResponse(
        UUID id,
        String username,
        List<String> roles) { }

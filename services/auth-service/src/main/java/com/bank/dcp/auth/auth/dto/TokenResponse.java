package com.bank.dcp.auth.auth.dto;


public record TokenResponse(
        String accessToken,
        String tokenType,
        long expiresIn,
        String refreshToken,
        TokenUserResponse user) { }

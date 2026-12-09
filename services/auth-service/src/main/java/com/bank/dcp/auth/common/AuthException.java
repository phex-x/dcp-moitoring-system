package com.bank.dcp.auth.common;

import org.springframework.http.HttpStatus;

public class AuthException extends RuntimeException {
    private final HttpStatus status;
    private final String code;

    public AuthException(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }

    public static AuthException unauthorized() {
        return new AuthException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_ERROR", "Authentication failed");
    }

    public static AuthException notFound() {
        return new AuthException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Requested resource was not found");
    }

    public static AuthException conflict(String message) {
        return new AuthException(HttpStatus.CONFLICT, "RESOURCE_CONFLICT", message);
    }

    public static AuthException businessRule(String message) {
        return new AuthException(HttpStatus.UNPROCESSABLE_ENTITY, "BUSINESS_RULE_VIOLATION", message);
    }
}

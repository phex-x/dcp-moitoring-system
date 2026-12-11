package com.bank.dcp.auth.common;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.beans.TypeMismatchException;

@RestControllerAdvice
public class AuthExceptionHandler {
    private final ProblemDetailWriter problemDetailWriter;

    public AuthExceptionHandler(ProblemDetailWriter problemDetailWriter) {
        this.problemDetailWriter = problemDetailWriter;
    }

    @ExceptionHandler(AuthException.class)
    public ProblemDetail authException(AuthException exception, HttpServletRequest request) {
        return problemDetailWriter.create(request, exception.getStatus(), exception.getCode(),
                exception.getStatus().getReasonPhrase(), exception.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail validation(MethodArgumentNotValidException exception, HttpServletRequest request) {
        Map<String, String> details = exception.getBindingResult().getFieldErrors().stream()
                .collect(java.util.stream.Collectors.toMap(FieldError::getField,
                        error -> error.getDefaultMessage() == null ? "Invalid value" : error.getDefaultMessage(),
                        (first, ignored) -> first));
        ProblemDetail problem = problemDetailWriter.create(request, HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR", "Validation failed", "One or more request fields are invalid");
        problem.setProperty("details", details);
        return problem;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, HandlerMethodValidationException.class,
            MethodArgumentTypeMismatchException.class, TypeMismatchException.class})
    public ProblemDetail malformedRequest(Exception exception, HttpServletRequest request) {
        return problemDetailWriter.create(request, HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR", "Invalid request", "The request body or parameters are invalid");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail conflict(DataIntegrityViolationException exception, HttpServletRequest request) {
        return problemDetailWriter.create(request, HttpStatus.CONFLICT,
                "RESOURCE_CONFLICT", "Resource conflict", "A resource with the same unique value already exists");
    }

    @ExceptionHandler({org.springframework.dao.DataAccessResourceFailureException.class,
            org.springframework.transaction.CannotCreateTransactionException.class})
    public ProblemDetail dependencyUnavailable(Exception exception, HttpServletRequest request) {
        return problemDetailWriter.create(request, HttpStatus.SERVICE_UNAVAILABLE,
                "DEPENDENCY_UNAVAILABLE", "Service unavailable", "An authentication dependency is unavailable");
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpected(Exception exception, HttpServletRequest request) {
        return problemDetailWriter.create(request, HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR", "Internal server error", "The request could not be completed");
    }
}

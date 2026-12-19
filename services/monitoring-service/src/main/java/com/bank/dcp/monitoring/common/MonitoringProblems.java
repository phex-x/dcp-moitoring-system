package com.bank.dcp.monitoring.common;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** Общий безопасный формат ошибок приложения и security. */
public final class MonitoringProblems {
    public static final String REQUEST_ID_ATTRIBUTE = "dcp.requestId";
    private MonitoringProblems() {}

    public static String normalizeRequestId(String value) {
        return value != null && value.matches("[A-Za-z0-9._:-]{1,128}")
                ? value : UUID.randomUUID().toString();
    }

    public static String requestId(HttpServletRequest request) {
        Object stored = request.getAttribute(REQUEST_ID_ATTRIBUTE);
        String id = stored instanceof String value && value.matches("[A-Za-z0-9._:-]{1,128}")
                ? value : normalizeRequestId(request.getHeader("X-Request-Id"));
        request.setAttribute(REQUEST_ID_ATTRIBUTE, id);
        return id;
    }

    public static ProblemDetail create(HttpServletRequest request, HttpStatus status, String code,
            String message, List<Map<String, String>> details) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, message);
        problem.setType(URI.create("about:blank"));
        // Не позволяем MVC автоматически отражать URI с некорректными path-параметрами.
        problem.setInstance(URI.create("about:blank"));
        problem.setTitle(status.getReasonPhrase());
        problem.setProperty("code", code);
        problem.setProperty("message", message);
        problem.setProperty("traceId", requestId(request));
        problem.setProperty("timestamp", Instant.now().toString());
        problem.setProperty("details", List.copyOf(details));
        return problem;
    }
}

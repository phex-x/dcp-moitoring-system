package com.bank.dcp.ecology.common;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

public final class ProblemResponses {
    private ProblemResponses() {}

    public static ProblemDetail create(HttpStatus status, String code, String message,
            String requestId, List<Map<String, String>> details) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create("about:blank"));
        problem.setTitle(status.getReasonPhrase());
        problem.setProperty("code", code);
        problem.setProperty("message", message);
        problem.setProperty("traceId", requestId == null || requestId.isBlank() ? UUID.randomUUID().toString() : requestId);
        problem.setProperty("timestamp", Instant.now().toString());
        problem.setProperty("details", details);
        return problem;
    }
}

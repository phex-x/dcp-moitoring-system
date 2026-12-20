package com.bank.dcp.ecology.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTraceFilter extends OncePerRequestFilter {
    public static String traceId(HttpServletRequest request) {
        Object existing = request.getAttribute("dcp.requestId");
        if (existing instanceof String value) return value;
        String id = request.getHeader("X-Request-Id");
        if (id == null || !id.matches("[A-Za-z0-9._:-]{1,128}")) id = UUID.randomUUID().toString();
        request.setAttribute("dcp.requestId", id);
        return id;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String id = traceId(request);
        response.setHeader("X-Request-Id", id);
        MDC.put("traceId", id);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove("traceId");
        }
    }
}

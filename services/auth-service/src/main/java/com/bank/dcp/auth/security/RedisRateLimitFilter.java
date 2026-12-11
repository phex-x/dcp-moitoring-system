package com.bank.dcp.auth.security;

import com.bank.dcp.auth.common.ProblemDetailWriter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RedisRateLimitFilter extends OncePerRequestFilter {
    private static final DefaultRedisScript<Long> INCREMENT_WITH_EXPIRY = new DefaultRedisScript<>(
            "local count = redis.call('INCR', KEYS[1]); "
                    + "if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]); end; "
                    + "return count", Long.class);

    private final StringRedisTemplate redisTemplate;
    private final AuthRateLimitProperties properties;
    private final ProblemDetailWriter problemDetailWriter;

    public RedisRateLimitFilter(StringRedisTemplate redisTemplate,
                                AuthRateLimitProperties properties,
                                ProblemDetailWriter problemDetailWriter) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.problemDetailWriter = problemDetailWriter;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            chain.doFilter(request, response);
            return;
        }
        RateLimit limit = limitFor(request.getMethod(), request.getRequestURI());
        if (limit == null) {
            chain.doFilter(request, response);
            return;
        }

        String redisKey = "auth:rate:" + digest(clientIp(request) + ":" + limit.bucket());
        long windowSeconds = Math.max(1, properties.getWindow().toSeconds());
        Long count;
        try {
            count = redisTemplate.execute(INCREMENT_WITH_EXPIRY, List.of(redisKey), Long.toString(windowSeconds));
        } catch (RedisConnectionFailureException exception) {
            problemDetailWriter.write(request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    "DEPENDENCY_UNAVAILABLE", "Authentication temporarily unavailable",
                    "The authentication rate limiter is unavailable");
            return;
        } catch (RuntimeException exception) {
            problemDetailWriter.write(request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    "DEPENDENCY_UNAVAILABLE", "Authentication temporarily unavailable",
                    "The authentication rate limiter is unavailable");
            return;
        }

        if (count == null) {
            problemDetailWriter.write(request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    "DEPENDENCY_UNAVAILABLE", "Authentication temporarily unavailable",
                    "The authentication rate limiter is unavailable");
            return;
        }
        if (count > limit.maximum()) {
            response.setHeader("Retry-After", Long.toString(windowSeconds));
            problemDetailWriter.write(request, response, HttpStatus.TOO_MANY_REQUESTS,
                    "RATE_LIMIT_EXCEEDED", "Too many requests", "Try again after the rate limit window");
            return;
        }
        chain.doFilter(request, response);
    }

    private RateLimit limitFor(String method, String path) {
        if ("POST".equalsIgnoreCase(method) && "/api/v1/auth/login".equals(path)) {
            return new RateLimit("login", properties.getLoginLimit());
        }
        if ("POST".equalsIgnoreCase(method) && "/api/v1/auth/register".equals(path)) {
            return new RateLimit("register", properties.getRegisterLimit());
        }
        if ("POST".equalsIgnoreCase(method) && "/api/v1/auth/refresh".equals(path)) {
            return new RateLimit("refresh", properties.getRefreshLimit());
        }
        if (path.startsWith("/api/v1/users/") || "/api/v1/users".equals(path)
                || "/api/v1/roles".equals(path) || "/api/v1/audit/auth".equals(path)) {
            return new RateLimit("sensitive", properties.getSensitiveLimit());
        }
        return null;
    }

    private String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required by the Java runtime", exception);
        }
    }

    private String clientIp(HttpServletRequest request) {
        String gatewayClientIp = request.getHeader("X-Auth-Client-IP");
        if (gatewayClientIp != null && !gatewayClientIp.isBlank()) {
            String candidate = gatewayClientIp.trim();
            if (candidate.matches("(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])(?:\\.(?:25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])){3}")) {
                return candidate;
            }
            if (candidate.contains(":") && candidate.matches("[0-9a-fA-F:]{2,45}")) {
                try {
                    return java.net.InetAddress.getByName(candidate).getHostAddress();
                } catch (java.net.UnknownHostException ignored) {
                    // Invalid gateway header falls back to the transport peer.
                }
            }
        }
        return request.getRemoteAddr();
    }

    private record RateLimit(String bucket, long maximum) { }
}

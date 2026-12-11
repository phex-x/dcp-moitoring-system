package com.bank.dcp.auth;

import com.bank.dcp.auth.common.ProblemDetailWriter;
import com.bank.dcp.auth.security.AuthRateLimitProperties;
import com.bank.dcp.auth.security.RedisRateLimitFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthRateLimitTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final FilterChain chain = mock(FilterChain.class);
    private final AuthRateLimitProperties properties = new AuthRateLimitProperties();
    private RedisRateLimitFilter filter;

    @BeforeEach
    void setup() {
        properties.setWindow(Duration.ofSeconds(60));
        properties.setLoginLimit(5);
        filter = new RedisRateLimitFilter(redis, properties, new ProblemDetailWriter(new ObjectMapper()));
    }

    @Test
    void limitReturns429RetryAfterAndNoSecret() throws Exception {
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(6L);
        var response = new MockHttpServletResponse();
        filter.doFilter(loginRequest(), response, chain);
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("60");
        assertThat(response.getContentAsString()).contains("RATE_LIMIT_EXCEEDED", "traceId", "timestamp");
        verifyNoInteractions(chain);
    }

    @Test
    void redisFailureIsClosedWith503() throws Exception {
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("internal-host-secret"));
        var response = new MockHttpServletResponse();
        filter.doFilter(loginRequest(), response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("DEPENDENCY_UNAVAILABLE").doesNotContain("internal-host-secret");
        verifyNoInteractions(chain);
    }

    @Test
    void allowedRequestContinuesAndHealthDoesNotNeedRedis() throws Exception {
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), anyList(), any(Object[].class)))
                .thenReturn(5L);
        var login = loginRequest();
        var response = new MockHttpServletResponse();
        filter.doFilter(login, response, chain);
        verify(chain).doFilter(login, response);
        reset(redis, chain);
        var health = new MockHttpServletRequest("GET", "/actuator/health");
        filter.doFilter(health, response, chain);
        verifyNoInteractions(redis);
        verify(chain).doFilter(health, response);
    }

    private MockHttpServletRequest loginRequest() {
        var request = new MockHttpServletRequest("POST", "/api/v1/auth/login");
        request.setRemoteAddr("127.0.0.1");
        return request;
    }
}

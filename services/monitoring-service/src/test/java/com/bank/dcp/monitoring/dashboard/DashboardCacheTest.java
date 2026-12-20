package com.bank.dcp.monitoring.dashboard;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DashboardCacheTest {
    private static final String VERSION_QUERY = "SELECT version::text FROM dashboard_cache_version WHERE singleton";
    private static final String KEY = "dcp:monitoring:v1:dashboard:version:sample";
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DashboardCache cache = new DashboardCache(redis, new ObjectMapper(), jdbc);
    private final TypeReference<Integer> type = new TypeReference<>() {};
    private final AtomicInteger loads = new AtomicInteger();

    @BeforeEach void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        when(jdbc.queryForObject(VERSION_QUERY, String.class)).thenReturn("version");
    }

    @Test void hitDoesNotReloadOrRefreshTtl() {
        when(values.get(KEY)).thenReturn("7");
        assertThat(cache.get("sample", type, loads::incrementAndGet)).isEqualTo(7);
        assertThat(loads.get()).isZero();
        verify(values, never()).set(anyString(), anyString(), any(Duration.class));
    }

    @Test void redisOutageFallsBackToLoaderEvenWhenWriteFails() {
        when(values.get(KEY)).thenThrow(new RedisConnectionFailureException("test outage"));
        doThrow(new RedisConnectionFailureException("test outage")).when(values)
                .set(eq(KEY), eq("1"), eq(Duration.ofSeconds(60)));
        assertThat(cache.get("sample", type, loads::incrementAndGet)).isEqualTo(1);
        assertThat(loads.get()).isEqualTo(1);
    }

    @Test void corruptedNullIsReloadedAndSuccessfulResultHasTtl() {
        when(values.get(KEY)).thenReturn("null");
        assertThat(cache.get("sample", type, loads::incrementAndGet)).isEqualTo(1);
        verify(values).set(KEY, "1", Duration.ofSeconds(60));
    }
}

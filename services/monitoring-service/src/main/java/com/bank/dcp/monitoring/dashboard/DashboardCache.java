package com.bank.dcp.monitoring.dashboard;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "dcp-backend.cache-enabled", havingValue = "true")
public class DashboardCache {
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final JdbcTemplate jdbc;

    public <T> T get(String requestKey, TypeReference<T> type, Supplier<T> loader) {
        String version = jdbc.queryForObject("SELECT version::text FROM dashboard_cache_version WHERE singleton", String.class);
        String key = "dcp:monitoring:v1:dashboard:" + version + ":" + requestKey;
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                T result = json.readValue(cached, type);
                if (result != null) return result;
            }
        } catch (Exception unavailable) {
            // Redis is an optional read optimization.
        }
        T result = loader.get();
        if (result != null) {
            try {
                redis.opsForValue().set(key, json.writeValueAsString(result), Duration.ofSeconds(60));
            } catch (Exception unavailable) {
                // The database remains authoritative.
            }
        }
        return result;
    }
}

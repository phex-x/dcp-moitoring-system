package com.bank.dcp.ecology.common;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Версия записи БД входит в ключ. После commit старое значение становится
 * недоступным для новых читателей, даже если Redis в момент записи недоступен.
 */
@Component
public class EcologyReadCache {
    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final boolean enabled;

    public EcologyReadCache(StringRedisTemplate redis, ObjectMapper json,
            @Value("${dcp.cache.enabled:false}") boolean enabled) {
        this.redis = redis;
        this.json = json;
        this.enabled = enabled;
    }

    public JsonNode get(String key, Duration ttl, Supplier<JsonNode> loader) {
        if (!enabled) return loader.get();
        String fullKey = "dcp:ecology:v1:" + key;
        try {
            String cached = redis.opsForValue().get(fullKey);
            if (cached != null) {
                JsonNode value = json.reader().with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readTree(cached);
                if (value != null && value.isObject()) return value;
            }
        } catch (Exception ignored) {
            // Redis — необязательный ускоритель чтения.
        }
        JsonNode value = loader.get();
        if (value != null && !value.isNull()) {
            try {
                redis.opsForValue().set(fullKey, value.toString(), ttl);
            } catch (RuntimeException ignored) {
                // Источник истины остаётся в PostgreSQL.
            }
        }
        return value;
    }
}

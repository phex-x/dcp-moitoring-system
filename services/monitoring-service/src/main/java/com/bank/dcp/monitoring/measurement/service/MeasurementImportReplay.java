package com.bank.dcp.monitoring.measurement.service;

import com.bank.dcp.monitoring.common.exception.InvalidRequestException;
import com.bank.dcp.monitoring.common.exception.ResourceConflictException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Вызывается внутри транзакции импорта: ключ и ответ коммитятся вместе с измерениями. */
@Component
@RequiredArgsConstructor
public class MeasurementImportReplay {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public <T> T execute(String subject, String operation, String key, Object request,
                         Class<T> type, Supplier<T> action) {
        if (key == null) return action.get();
        if (!key.matches("[A-Za-z0-9._:-]{1,128}")) {
            throw new InvalidRequestException("Invalid Idempotency-Key");
        }
        if (subject == null || subject.isBlank() || subject.length() > 255) {
            throw new InvalidRequestException("Invalid JWT subject");
        }
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(canonical(json.valueToTree(request)).getBytes(StandardCharsets.UTF_8)));
            // ON CONFLICT ждёт конкурирующий commit, не переводя JPA-транзакцию в rollback-only.
            int claimed = jdbc.update("""
                    INSERT INTO measurement_import_keys(subject,operation,idempotency_key,request_hash,created_at)
                    VALUES (?,?,?,?,CURRENT_TIMESTAMP) ON CONFLICT DO NOTHING
                    """, subject, operation, key, hash);
            if (claimed == 0) {
                var stored = jdbc.queryForMap("""
                        SELECT request_hash,response_json::text AS response FROM measurement_import_keys
                        WHERE subject=? AND operation=? AND idempotency_key=?
                        """, subject, operation, key);
                if (!hash.equals(stored.get("request_hash"))) {
                    throw new ResourceConflictException("Idempotency-Key was already used with another request");
                }
                return json.readValue((String) stored.get("response"), type);
            }
            T response = action.get();
            jdbc.update("""
                    UPDATE measurement_import_keys SET response_json=CAST(? AS jsonb)
                    WHERE subject=? AND operation=? AND idempotency_key=?
                    """, json.writeValueAsString(response), subject, operation, key);
            return response;
        } catch (com.fasterxml.jackson.core.JsonProcessingException | java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot encode import result", e);
        }
    }

    private String canonical(JsonNode node) {
        if (node.isNumber()) return node.decimalValue().stripTrailingZeros().toPlainString();
        if (node.isObject()) {
            var sorted = new TreeMap<String, String>();
            node.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), canonical(entry.getValue())));
            return sorted.entrySet().stream()
                    .map(entry -> "\"" + entry.getKey() + "\":" + entry.getValue())
                    .collect(Collectors.joining(",", "{", "}"));
        }
        if (node.isArray()) {
            var parts = new ArrayList<String>();
            node.forEach(value -> parts.add(canonical(value)));
            return "[" + String.join(",", parts) + "]";
        }
        return node.toString();
    }
}

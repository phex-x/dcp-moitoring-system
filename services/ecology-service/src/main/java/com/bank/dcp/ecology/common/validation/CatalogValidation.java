package com.bank.dcp.ecology.common.validation;

import com.bank.dcp.ecology.common.exception.InvalidRequestException;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

public final class CatalogValidation {
    private CatalogValidation() {}

    public static String required(String value, int maxLength, String field) {
        String normalized = optional(value, maxLength, field);
        if (normalized == null) throw new InvalidRequestException(field + ": обязательное непустое значение");
        return normalized;
    }

    public static String optional(String value, int maxLength, String field) {
        if (value == null) return null;
        String normalized = value.strip();
        if (normalized.length() > maxLength) throw new InvalidRequestException(field + ": превышена допустимая длина");
        return normalized.isEmpty() ? null : normalized;
    }

    public static String checksum(String value) {
        String normalized = optional(value, 64, "checksumSha256");
        if (normalized != null && !normalized.matches("[0-9a-fA-F]{64}"))
            throw new InvalidRequestException("checksumSha256: требуется 64 шестнадцатеричных символа");
        return normalized == null ? null : normalized.toLowerCase(Locale.ROOT);
    }

    public static void nonNegative(Long value, String field) {
        if (value != null && value < 0) throw new InvalidRequestException(field + ": значение должно быть неотрицательным");
    }

    public static void timeRange(Instant lower, Instant upper, String field) {
        if (lower != null && upper != null && lower.isAfter(upper))
            throw new InvalidRequestException(field + ": начало периода позже окончания");
    }

    public static PageRequest page(int page, int size, String sort, Set<String> allowedFields) {
        if (page < 0 || size < 1 || size > 100)
            throw new InvalidRequestException("page должен быть неотрицательным, size — от 1 до 100");
        String[] parts = sort == null ? new String[0] : sort.split(",", -1);
        if (parts.length != 2 || !allowedFields.contains(parts[0])
                || !(parts[1].equals("asc") || parts[1].equals("desc")))
            throw new InvalidRequestException("Неверное поле или направление сортировки");
        Sort ordering = Sort.by(new Sort.Order(parts[1].equals("asc") ? Sort.Direction.ASC : Sort.Direction.DESC, parts[0]))
                .and(Sort.by(Sort.Direction.ASC, "id"));
        return PageRequest.of(page, size, ordering);
    }

    public static String likePattern(String value) {
        return "%" + value.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}

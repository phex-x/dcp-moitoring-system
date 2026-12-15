package com.bank.dcp.auth.common;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.data.domain.Page;

@Schema(description = "Страница результатов.")
public record PageResponse<T>(
        @Schema(description = "Элементы текущей страницы") List<T> items,
        @Schema(description = "Номер страницы с 0", example = "0") int page,
        @Schema(description = "Размер страницы", example = "20") int size,
        @Schema(description = "Общее количество найденных элементов", example = "1") long totalElements,
        @Schema(description = "Общее количество страниц", example = "1") int totalPages) {
    public static <T> PageResponse<T> from(Page<T> result) {
        return new PageResponse<>(result.getContent(), result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages());
    }
}

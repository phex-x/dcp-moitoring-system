package com.bank.dcp.monitoring.collector;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.collector.dto.CollectorJobResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@Tag(name = "Задания сбора")
@RestController
@RequestMapping(Constants.Api.COLLECTOR_JOBS)
@RequiredArgsConstructor
public class CollectorJobController {
    private final CollectorJobService collectorJobService;

    @GetMapping
    @Operation(summary = "Получить список заданий сбора", description = "Постраничный список. page начинается с 0; size по умолчанию 20, максимум 100. Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public Page<CollectorJobResponse> list(@RequestParam(required = false) UUID sourceId, @ParameterObject @PageableDefault(size = Constants.Pagination.DEFAULT_PAGE_SIZE) Pageable pageable) {
        return collectorJobService.list(sourceId, pageable);
    }
}

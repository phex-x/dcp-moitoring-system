package com.bank.dcp.monitoring.source.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.collector.dto.CollectorJobResponse;
import com.bank.dcp.monitoring.collector.dto.CollectorSyncRequest;
import com.bank.dcp.monitoring.source.dto.MeasurementSourcePatchRequest;
import com.bank.dcp.monitoring.source.dto.MeasurementSourceRequest;
import com.bank.dcp.monitoring.source.dto.MeasurementSourceResponse;
import com.bank.dcp.monitoring.source.dto.SourceAvailabilityResponse;
import com.bank.dcp.monitoring.source.service.MeasurementSourceService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@Tag(name = "Источники измерений")
@RestController
@RequestMapping(Constants.Api.SOURCES)
@RequiredArgsConstructor
public class MeasurementSourceController {
    private final MeasurementSourceService measurementSourceService;

    @GetMapping
    @Operation(summary = "Получить список источников измерений", description = "Постраничный список. page начинается с 0; size по умолчанию 20, максимум 100. Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public Page<MeasurementSourceResponse> list(@ParameterObject @PageableDefault(size = Constants.Pagination.DEFAULT_PAGE_SIZE) Pageable pageable) {
        return measurementSourceService.list(pageable);
    }

    @GetMapping(Constants.Api.RESOURCE_ID)
    @Operation(summary = "Получить источник измерений по UUID", description = "Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public MeasurementSourceResponse getById(@PathVariable UUID id) {
        return measurementSourceService.getById(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Создать источник измерений", description = "Роли: ADMIN, STORAGE_ADMIN.")
    public MeasurementSourceResponse create(@Valid @RequestBody MeasurementSourceRequest request) {
        return measurementSourceService.create(request);
    }

    @PatchMapping(Constants.Api.RESOURCE_ID)
    @Operation(summary = "Частично обновить источник измерений", description = "Поля со значением null пропускаются. Роли: ADMIN, STORAGE_ADMIN.")
    public MeasurementSourceResponse patch(@PathVariable UUID id, @Valid @RequestBody MeasurementSourcePatchRequest request) {
        return measurementSourceService.patch(id, request);
    }

    @DeleteMapping(Constants.Api.RESOURCE_ID)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Деактивировать источник измерений", description = "Логическая деактивация; запись сохраняется. Роли: ADMIN, STORAGE_ADMIN.")
    public void deactivate(@PathVariable UUID id) {
        measurementSourceService.deactivate(id);
    }

    @PostMapping(Constants.Api.SOURCE_TEST)
    @Operation(summary = "Проверить доступность источника", description = "Проверка соединения с источником измерений. Роли: ADMIN, STORAGE_ADMIN.")
    public SourceAvailabilityResponse test(@PathVariable UUID id) {
        return measurementSourceService.test(id);
    }

    @PostMapping(Constants.Api.SOURCE_SYNC)
    @Operation(summary = "Собрать измерения из источника", description = "Синхронный запуск сбора. Без тела используются настройки по умолчанию. Роли: ADMIN, STORAGE_ADMIN.")
    public CollectorJobResponse synchronize(@PathVariable UUID id, @Valid @RequestBody(required = false) CollectorSyncRequest request) {
        return measurementSourceService.synchronize(id, request);
    }
}

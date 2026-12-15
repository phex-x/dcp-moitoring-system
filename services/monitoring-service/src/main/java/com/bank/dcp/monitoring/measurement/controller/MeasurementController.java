package com.bank.dcp.monitoring.measurement.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.measurement.dto.EnergyMeasurementRequest;
import com.bank.dcp.monitoring.measurement.dto.EnergyMeasurementResponse;
import com.bank.dcp.monitoring.measurement.dto.MeasurementBulkRequest;
import com.bank.dcp.monitoring.measurement.dto.MeasurementBulkResponse;
import com.bank.dcp.monitoring.measurement.dto.MeasurementFilter;
import com.bank.dcp.monitoring.measurement.dto.MeasurementSeriesPointResponse;
import com.bank.dcp.monitoring.measurement.service.MeasurementService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.util.UUID;

@Tag(name = "Измерения")
@RestController
@RequestMapping(Constants.Api.MEASUREMENTS)
@RequiredArgsConstructor
public class MeasurementController {
    private final MeasurementService measurementService;

    @GetMapping
    @Operation(summary = "Получить список измерений", description = "Постраничный список. page начинается с 0; size по умолчанию 50, максимум 100. Роли: ADMIN, STORAGE_ADMIN, AUDITOR, DATA_STEWARD.")
    public Page<EnergyMeasurementResponse> list(@ParameterObject @Valid @ModelAttribute MeasurementFilter filter, @ParameterObject @PageableDefault(size = Constants.Pagination.MEASUREMENT_PAGE_SIZE) Pageable pageable) {
        return measurementService.list(filter, pageable);
    }

    @GetMapping(Constants.Api.SERIES)
    @Operation(summary = "Получить временной ряд измерений", description = "Исходные точки без агрегации, постранично. page начинается с 0; size по умолчанию 100, максимум 100. Роли: ADMIN, STORAGE_ADMIN, AUDITOR, DATA_STEWARD.")
    public Page<MeasurementSeriesPointResponse> series(@ParameterObject @Valid @ModelAttribute MeasurementFilter filter, @ParameterObject @PageableDefault(size = Constants.Pagination.SERIES_PAGE_SIZE) Pageable pageable) {
        return measurementService.series(filter, pageable);
    }

    @GetMapping(Constants.Api.RESOURCE_ID)
    @Operation(summary = "Получить измерение по UUID", description = "Роли: ADMIN, STORAGE_ADMIN, AUDITOR, DATA_STEWARD.")
    public EnergyMeasurementResponse getById(@PathVariable UUID id) {
        return measurementService.getById(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Создать измерение", description = "Роли: ADMIN, STORAGE_ADMIN.")
    public EnergyMeasurementResponse create(@Valid @RequestBody EnergyMeasurementRequest request) {
        return measurementService.create(request);
    }

    @PostMapping(Constants.Api.BULK)
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Импортировать пакет измерений", description = "Атомарная загрузка от 1 до 1000 измерений. Роли: ADMIN, STORAGE_ADMIN.")
    public MeasurementBulkResponse createBulk(@Valid @RequestBody MeasurementBulkRequest request) {
        return measurementService.createBulk(request);
    }
}

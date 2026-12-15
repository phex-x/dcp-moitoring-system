package com.bank.dcp.monitoring.dashboard;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springdoc.core.annotations.ParameterObject;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.dashboard.dto.DashboardServerStatusResponse;
import com.bank.dcp.monitoring.dashboard.dto.DashboardSeriesPointResponse;
import com.bank.dcp.monitoring.dashboard.dto.DashboardSummaryResponse;
import jakarta.validation.constraints.DecimalMin;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.validation.annotation.Validated;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Tag(name = "Панель мониторинга")
@RestController
@RequiredArgsConstructor
@Validated
@RequestMapping(Constants.Api.DASHBOARD)
public class DashboardController {
    private final DashboardService dashboardService;

    @GetMapping(Constants.Api.DATA_CENTER_SUMMARY)
    @Operation(summary = "Получить сводку энергопотребления ЦОД", description = "Период from..to в ISO-8601 UTC. facilityEnergyKwh — энергия всего ЦОД в kWh для расчёта PUE; без неё pueAvailable=false. Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public DashboardSummaryResponse getDataCenterSummary(
            @PathVariable UUID dataCenterId,
            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant from,
            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant to,
            @RequestParam(required = false)
            @DecimalMin(Constants.Validation.MIN_NON_NEGATIVE)
            BigDecimal facilityEnergyKwh
    ) {
        return dashboardService.getSummary(dataCenterId, from, to, facilityEnergyKwh);
    }

    @GetMapping(Constants.Api.DATA_CENTER_POWER_ENERGY_SERIES)
    @Operation(summary = "Получить агрегированный ряд мощности и энергии ЦОД", description = "Интервал HOUR или DAY, период from..to в ISO-8601 UTC. Мощность в W, энергия в kWh. Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public List<DashboardSeriesPointResponse> getDataCenterPowerEnergySeries(
            @PathVariable UUID dataCenterId,
            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant from,
            @RequestParam
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
            Instant to,
            @RequestParam(defaultValue = Constants.Dashboard.DEFAULT_INTERVAL)
            DashboardInterval interval
    ) {
        return dashboardService.getPowerEnergySeries(dataCenterId, from, to, interval);
    }

    @GetMapping(Constants.Api.DATA_CENTER_SERVER_STATUS)
    @Operation(summary = "Получить количество серверов ЦОД по статусам", description = "Роли: ADMIN, STORAGE_ADMIN, AUDITOR.")
    public DashboardServerStatusResponse getDataCenterServerStatus(@PathVariable UUID dataCenterId) {
        return dashboardService.getServerStatus(dataCenterId);
    }
}

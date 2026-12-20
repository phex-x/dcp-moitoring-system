package com.bank.dcp.monitoring.dashboard;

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

@RestController
@RequiredArgsConstructor
@Validated
@RequestMapping(Constants.Api.DASHBOARD)
public class DashboardController {
    private final DashboardService dashboardService;

    @GetMapping(Constants.Api.DATA_CENTER_SUMMARY)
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
    public DashboardServerStatusResponse getDataCenterServerStatus(@PathVariable UUID dataCenterId) {
        return dashboardService.getServerStatus(dataCenterId);
    }
    @GetMapping("/data-centers/{dataCenterId}/top-servers")
    public List<com.bank.dcp.monitoring.dashboard.dto.TopServerResponse> getTopServers(
            @PathVariable UUID dataCenterId, @RequestParam Instant from, @RequestParam Instant to,
            @RequestParam(defaultValue = "10") int limit) {
        return dashboardService.getTopServers(dataCenterId, from, to, limit);
    }
}

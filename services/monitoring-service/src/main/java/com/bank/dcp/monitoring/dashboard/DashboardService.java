package com.bank.dcp.monitoring.dashboard;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.InfrastructureStatus;
import com.bank.dcp.monitoring.common.exception.InvalidRequestException;
import com.bank.dcp.monitoring.common.exception.ResourceNotFoundException;
import com.bank.dcp.monitoring.dashboard.dto.DashboardServerStatusResponse;
import com.bank.dcp.monitoring.dashboard.dto.DashboardSeriesPointResponse;
import com.bank.dcp.monitoring.dashboard.dto.DashboardSummaryResponse;
import com.bank.dcp.monitoring.dashboard.dto.ServerStatusCountResponse;
import com.bank.dcp.monitoring.datacenter.entity.DataCenter;
import com.bank.dcp.monitoring.datacenter.repository.DataCenterRepository;
import com.bank.dcp.monitoring.measurement.repository.EnergyMeasurementRepository;
import com.bank.dcp.monitoring.server.repository.ServerRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DashboardService {
    private final DataCenterRepository dataCenterRepository;
    private final EnergyMeasurementRepository measurementRepository;
    private final ServerRepository serverRepository;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private DashboardCache cache;

    private <T> T cached(String key, com.fasterxml.jackson.core.type.TypeReference<T> type,
                         java.util.function.Supplier<T> loader) {
        return cache == null ? loader.get() : cache.get(key, type, loader);
    }

    public DashboardSummaryResponse getSummary(
            UUID dataCenterId,
            Instant from,
            Instant to,
            BigDecimal facilityEnergyKwh
    ) {
        validatePeriod(from, to);
        validateFacilityEnergy(facilityEnergyKwh);
        return cached("summary:" + dataCenterId + ":" + from + ":" + to + ":" + facilityEnergyKwh,
                new com.fasterxml.jackson.core.type.TypeReference<DashboardSummaryResponse>() {},
                () -> computeSummary(dataCenterId, from, to, facilityEnergyKwh));
    }

    private DashboardSummaryResponse computeSummary(UUID dataCenterId, Instant from, Instant to, BigDecimal facilityEnergyKwh) {
        DataCenter dataCenter = getDataCenterById(dataCenterId);
        EnergyMeasurementRepository.DashboardAggregateProjection aggregate = measurementRepository
                .getDashboardAggregate(dataCenterId, from, to);
        Map<InfrastructureStatus, Long> serverCounts = getServerCounts(dataCenterId);
        BigDecimal energyKwh = aggregate.getEnergyKwh();
        boolean pueAvailable = Objects.nonNull(facilityEnergyKwh)
                && energyKwh.compareTo(BigDecimal.ZERO) > 0;
        BigDecimal pue = pueAvailable
                ? facilityEnergyKwh.divide(energyKwh, Constants.Dashboard.PUE_SCALE, RoundingMode.HALF_UP)
                : null;

        return DashboardSummaryResponse.builder()
                .dataCenterId(dataCenter.getId())
                .dataCenterName(dataCenter.getName())
                .from(from)
                .to(to)
                .serverCount(getServerCount(serverCounts))
                .activeServerCount(getServerCount(serverCounts, InfrastructureStatus.ACTIVE))
                .inactiveServerCount(getServerCount(serverCounts, InfrastructureStatus.INACTIVE))
                .maintenanceServerCount(getServerCount(serverCounts, InfrastructureStatus.MAINTENANCE))
                .decommissionedServerCount(getServerCount(serverCounts, InfrastructureStatus.DECOMMISSIONED))
                .averagePowerW(aggregate.getAveragePowerW())
                .energyKwh(energyKwh)
                .pueTarget(dataCenter.getPueTarget())
                .pue(pue)
                .pueAvailable(pueAvailable)
                .build();
    }

    public List<DashboardSeriesPointResponse> getPowerEnergySeries(
            UUID dataCenterId,
            Instant from,
            Instant to,
            DashboardInterval interval
    ) {
        validatePeriod(from, to);
        validateSeriesWindow(from, to, interval);
        return cached("series:" + dataCenterId + ":" + from + ":" + to + ":" + interval,
                new com.fasterxml.jackson.core.type.TypeReference<List<DashboardSeriesPointResponse>>() {},
                () -> computeSeries(dataCenterId, from, to, interval));
    }

    private List<DashboardSeriesPointResponse> computeSeries(UUID dataCenterId, Instant from, Instant to, DashboardInterval interval) {
        getDataCenterById(dataCenterId);
        return measurementRepository.getDashboardSeries(
                        dataCenterId,
                        from,
                        to,
                        interval.getDatabaseTruncationUnit()
                )
                .stream()
                .map(point -> DashboardSeriesPointResponse.builder()
                        .timestamp(point.getBucketTimestamp())
                        .powerW(point.getPowerW())
                        .energyKwh(point.getEnergyKwh())
                        .build())
                .toList();
    }

    public DashboardServerStatusResponse getServerStatus(UUID dataCenterId) {
        return cached("status:" + dataCenterId,
                new com.fasterxml.jackson.core.type.TypeReference<DashboardServerStatusResponse>() {},
                () -> computeServerStatus(dataCenterId));
    }

    public List<com.bank.dcp.monitoring.dashboard.dto.TopServerResponse> getTopServers(UUID dataCenterId, Instant from,
                                                                                     Instant to, int limit) {
        validatePeriod(from, to);
        if (limit < 1 || limit > 100) throw new InvalidRequestException("Некорректный limit");
        return cached("top:" + dataCenterId + ":" + from + ":" + to + ":" + limit,
                new com.fasterxml.jackson.core.type.TypeReference<List<com.bank.dcp.monitoring.dashboard.dto.TopServerResponse>>() {},
                () -> {
                    getDataCenterById(dataCenterId);
                    return measurementRepository.getTopServers(dataCenterId, from, to, limit).stream()
                            .map(row -> new com.bank.dcp.monitoring.dashboard.dto.TopServerResponse(
                                    row.getServerId(), row.getServerName(), row.getEnergyKwh(), row.getAvgPowerW(),
                                    row.getMeasurementCount())).toList();
                });
    }

    private DashboardServerStatusResponse computeServerStatus(UUID dataCenterId) {
        getDataCenterById(dataCenterId);
        Map<InfrastructureStatus, Long> serverCounts = getServerCounts(dataCenterId);
        List<ServerStatusCountResponse> statuses = Stream.of(InfrastructureStatus.values())
                .map(status -> ServerStatusCountResponse.builder()
                        .status(status)
                        .count(getServerCount(serverCounts, status))
                        .build())
                .toList();

        return DashboardServerStatusResponse.builder()
                .dataCenterId(dataCenterId)
                .statuses(statuses)
                .build();
    }

    private Map<InfrastructureStatus, Long> getServerCounts(UUID dataCenterId) {
        return serverRepository.getStatusCountsByDataCenterId(dataCenterId)
                .stream()
                .collect(Collectors.toMap(
                        ServerRepository.ServerStatusCountProjection::getStatus,
                        ServerRepository.ServerStatusCountProjection::getServerCount,
                        Long::sum,
                        () -> new EnumMap<>(InfrastructureStatus.class)
                ));
    }

    private long getServerCount(Map<InfrastructureStatus, Long> serverCounts) {
        return serverCounts.values().stream()
                .mapToLong(Long::longValue)
                .sum();
    }

    private long getServerCount(Map<InfrastructureStatus, Long> serverCounts, InfrastructureStatus status) {
        return serverCounts.getOrDefault(status, Constants.Validation.ZERO_COUNT);
    }

    private DataCenter getDataCenterById(UUID id) {
        return dataCenterRepository.getDataCenterById(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.DATA_CENTER, id));
    }

    private void validatePeriod(Instant from, Instant to) {
        if (Objects.isNull(from) || Objects.isNull(to) || from.isAfter(to)
                || Duration.between(from, to).compareTo(Duration.ofDays(366)) > 0) {
            throw new InvalidRequestException(Constants.Messages.INVALID_TIME_RANGE);
        }
    }

    private void validateSeriesWindow(Instant from, Instant to, DashboardInterval interval) {
        if (interval == null) {
            throw new InvalidRequestException("Некорректный интервал dashboard");
        }
        ChronoUnit unit = interval == DashboardInterval.HOUR ? ChronoUnit.HOURS : ChronoUnit.DAYS;
        try {
            long buckets = Math.addExact(unit.between(from.truncatedTo(unit), to.truncatedTo(unit)), 1);
            if (buckets > 1000) throw new InvalidRequestException("Dashboard допускает максимум 1000 интервалов");
        } catch (java.time.DateTimeException | ArithmeticException exception) {
            throw new InvalidRequestException("Некорректный период dashboard");
        }
    }

    private void validateFacilityEnergy(BigDecimal facilityEnergyKwh) {
        if (Objects.nonNull(facilityEnergyKwh) && facilityEnergyKwh.compareTo(BigDecimal.ZERO) < 0) {
            throw new InvalidRequestException(Constants.Messages.INVALID_FACILITY_ENERGY);
        }
    }
}

package com.bank.dcp.monitoring.blockers;

import com.bank.dcp.monitoring.common.exception.InvalidRequestException;
import com.bank.dcp.monitoring.dashboard.DashboardInterval;
import com.bank.dcp.monitoring.dashboard.DashboardService;
import com.bank.dcp.monitoring.datacenter.entity.DataCenter;
import com.bank.dcp.monitoring.datacenter.repository.DataCenterRepository;
import com.bank.dcp.monitoring.measurement.repository.EnergyMeasurementRepository;
import com.bank.dcp.monitoring.server.repository.ServerRepository;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DashboardWindowTest {
    private final DataCenterRepository centers=mock(DataCenterRepository.class);
    private final EnergyMeasurementRepository measurements=mock(EnergyMeasurementRepository.class);
    private final ServerRepository servers=mock(ServerRepository.class);
    private final DashboardService service=new DashboardService(centers,measurements,servers);
    private final UUID id=UUID.randomUUID();
    private final Instant start=Instant.parse("2026-01-01T00:00:00Z");
    @Test void hourBoundaryUsesInclusiveUtcBucketsBeforeQuery() {
        when(centers.getDataCenterById(id)).thenReturn(Optional.of(DataCenter.builder().id(id).name("DC").build()));
        when(measurements.getDashboardSeries(any(),any(),any(),any())).thenReturn(List.of());
        service.getPowerEnergySeries(id,start,start.plus(Duration.ofHours(999)).plusSeconds(3599),DashboardInterval.HOUR);
        verify(measurements).getDashboardSeries(any(),any(),any(),eq("hour"));
        clearInvocations(centers,measurements,servers);
        assertThatThrownBy(()->service.getPowerEnergySeries(id,start,start.plus(Duration.ofHours(1000)),DashboardInterval.HOUR))
                .isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(centers,measurements,servers);
    }
    @Test void dayWindowAndSummaryRespectDurationLimitBeforeQuery() {
        when(centers.getDataCenterById(id)).thenReturn(Optional.of(DataCenter.builder().id(id).name("DC").build()));
        when(measurements.getDashboardSeries(any(),any(),any(),any())).thenReturn(List.of());
        service.getPowerEnergySeries(id,start,start.plus(Duration.ofDays(366)),DashboardInterval.DAY);
        clearInvocations(centers,measurements,servers);
        assertThatThrownBy(()->service.getPowerEnergySeries(id,start,start.plus(Duration.ofDays(367)),DashboardInterval.DAY))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(()->service.getSummary(id,start,start.plus(Duration.ofDays(366)).plusNanos(1),BigDecimal.ZERO))
                .isInstanceOf(InvalidRequestException.class);
        assertThatThrownBy(()->service.getPowerEnergySeries(id,start,start,null)).isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(centers,measurements,servers);
    }
    @Test void equalInstantIsOneBucketAndExtremePeriodIsRejected() {
        when(centers.getDataCenterById(id)).thenReturn(Optional.of(DataCenter.builder().id(id).name("DC").build()));
        when(measurements.getDashboardSeries(any(),any(),any(),any())).thenReturn(List.of());
        service.getPowerEnergySeries(id,start,start,DashboardInterval.HOUR);
        clearInvocations(centers,measurements,servers);
        assertThatThrownBy(()->service.getPowerEnergySeries(id,Instant.MIN,Instant.MAX,DashboardInterval.DAY))
                .isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(centers,measurements,servers);
    }
}

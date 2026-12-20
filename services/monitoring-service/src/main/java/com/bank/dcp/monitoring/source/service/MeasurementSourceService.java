package com.bank.dcp.monitoring.source.service;

import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.PageableValidator;
import com.bank.dcp.monitoring.common.enums.MeasurementSourceStatus;
import com.bank.dcp.monitoring.common.enums.MeasurementSourceType;
import com.bank.dcp.monitoring.common.exception.BusinessRuleViolationException;
import com.bank.dcp.monitoring.common.exception.ResourceNotFoundException;
import com.bank.dcp.monitoring.collector.dto.CollectorSyncRequest;
import com.bank.dcp.monitoring.collector.dto.CollectorJobResponse;
import com.bank.dcp.monitoring.collector.entity.CollectorJob;
import com.bank.dcp.monitoring.collector.mapper.CollectorJobMapper;
import com.bank.dcp.monitoring.collector.repository.CollectorJobRepository;
import com.bank.dcp.monitoring.collector.TelemetryCollector;
import com.bank.dcp.monitoring.datacenter.entity.DataCenter;
import com.bank.dcp.monitoring.datacenter.repository.DataCenterRepository;
import com.bank.dcp.monitoring.measurement.entity.EnergyMeasurement;
import com.bank.dcp.monitoring.measurement.repository.EnergyMeasurementRepository;
import com.bank.dcp.monitoring.source.dto.MeasurementSourcePatchRequest;
import com.bank.dcp.monitoring.source.dto.MeasurementSourceRequest;
import com.bank.dcp.monitoring.source.dto.MeasurementSourceResponse;
import com.bank.dcp.monitoring.source.dto.SourceAvailabilityResponse;
import com.bank.dcp.monitoring.source.entity.MeasurementSource;
import com.bank.dcp.monitoring.source.mapper.MeasurementSourceMapper;
import com.bank.dcp.monitoring.source.repository.MeasurementSourceRepository;
import lombok.RequiredArgsConstructor;
import com.bank.dcp.monitoring.audit.MonitoringAuditService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MeasurementSourceService {
    private final MonitoringAuditService audit;
    private static final int DEFAULT_SAMPLES_PER_SERVER = Constants.Validation.DEFAULT_SAMPLES_PER_SERVER;

    private final MeasurementSourceRepository sourceRepository;
    private final com.bank.dcp.monitoring.collector.CollectorSyncService syncService;
    private final DataCenterRepository dataCenterRepository;
    private final CollectorJobRepository jobRepository;
    private final EnergyMeasurementRepository measurementRepository;
    private final MeasurementSourceMapper sourceMapper;
    private final CollectorJobMapper jobMapper;
    private final TelemetryCollector telemetryCollector;

    public Page<MeasurementSourceResponse> list(Pageable pageable) {
        Pageable safePageable = PageableValidator.validate(
                pageable,
                Constants.SortFields.NAME,
                Constants.SortFields.NAME,
                Constants.SortFields.TYPE,
                Constants.SortFields.STATUS,
                Constants.SortFields.POLL_INTERVAL_SEC
        );

        return sourceRepository.findAll(safePageable).map(sourceMapper::toResponse);
    }

    public MeasurementSourceResponse getById(UUID id) {
        return sourceMapper.toResponse(getSourceById(id));
    }

    @Transactional
    public MeasurementSourceResponse create(MeasurementSourceRequest request) {
        DataCenter dataCenter = getDataCenterById(request.dataCenterId());
        MeasurementSource source = sourceMapper.toEntity(request, dataCenter);
        MeasurementSource savedSource = sourceRepository.saveAndFlush(source);

        var response = sourceMapper.toResponse(savedSource);
        audit.append("CREATE", "MEASUREMENT_SOURCE", savedSource.getId(), null, response);
        return response;
    }

    @Transactional
    public MeasurementSourceResponse patch(UUID id, MeasurementSourcePatchRequest request) {
        MeasurementSource source = sourceRepository.findForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.SOURCE, id));
        var before = sourceMapper.toResponse(source);
        if (Objects.nonNull(request.status()) && !source.getStatus().canTransitionTo(request.status())) {
            throw new BusinessRuleViolationException(Constants.Messages.INVALID_SOURCE_STATUS_TRANSITION);
        }
        DataCenter dataCenter = Objects.isNull(request.dataCenterId())
                ? null
                : getDataCenterById(request.dataCenterId());
        sourceMapper.patch(request, dataCenter, source);

        MeasurementSource savedSource = sourceRepository.saveAndFlush(source);
        var response = sourceMapper.toResponse(savedSource);
        audit.append("PATCH", "MEASUREMENT_SOURCE", id, before, response);
        return response;
    }

    @Transactional
    public void deactivate(UUID id) {
        MeasurementSource source = sourceRepository.findForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.SOURCE, id));
        var before = sourceMapper.toResponse(source);
        if (!source.getStatus().canTransitionTo(MeasurementSourceStatus.INACTIVE)) {
            throw new BusinessRuleViolationException(Constants.Messages.SOURCE_CANNOT_BE_INACTIVE);
        }
        sourceMapper.deactivate(source);
        sourceRepository.saveAndFlush(source);
        audit.append("DEACTIVATE", "MEASUREMENT_SOURCE", id, before, sourceMapper.toResponse(source));
    }

    @Transactional
    public SourceAvailabilityResponse test(UUID id) {
        MeasurementSource source = sourceRepository.findForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.SOURCE, id));
        Instant checkedAt = Instant.now();
        boolean available = source.getStatus() != MeasurementSourceStatus.INACTIVE;
        if (available && source.getType() != MeasurementSourceType.SIMULATOR) {
            try {
                telemetryCollector.collect(source, 1);
            } catch (RuntimeException failure) {
                available = false;
            }
        }
        String message = available
                ? (source.getType() == MeasurementSourceType.SIMULATOR
                        ? Constants.Messages.SIMULATOR_SOURCE_AVAILABLE : "Source is available")
                : Constants.Messages.SOURCE_UNAVAILABLE;

        if (available) {
            sourceMapper.recordProbeSuccess(source, checkedAt);
        } else {
            sourceMapper.recordProbeFailure(source, checkedAt, message);
        }
        sourceRepository.saveAndFlush(source);

        return SourceAvailabilityResponse.builder()
                .sourceId(source.getId())
                .available(available)
                .message(message)
                .checkedAt(checkedAt)
                .build();
    }

    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public CollectorJobResponse synchronize(UUID id, CollectorSyncRequest request) {
        return syncService.synchronize(id, request, false);
    }

    private MeasurementSource getSourceById(UUID id) {
        return sourceRepository.getMeasurementSourceById(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.SOURCE, id));
    }

    private DataCenter getDataCenterById(UUID id) {
        return dataCenterRepository.getDataCenterById(id)
                .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.DATA_CENTER, id));
    }
}

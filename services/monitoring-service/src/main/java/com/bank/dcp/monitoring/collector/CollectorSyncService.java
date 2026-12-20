package com.bank.dcp.monitoring.collector;

import com.bank.dcp.monitoring.collector.dto.*;
import com.bank.dcp.monitoring.collector.mapper.CollectorJobMapper;
import com.bank.dcp.monitoring.collector.repository.CollectorJobRepository;
import com.bank.dcp.monitoring.common.Constants;
import com.bank.dcp.monitoring.common.enums.*;
import com.bank.dcp.monitoring.common.exception.*;
import com.bank.dcp.monitoring.measurement.repository.EnergyMeasurementRepository;
import com.bank.dcp.monitoring.source.entity.MeasurementSource;
import com.bank.dcp.monitoring.source.mapper.MeasurementSourceMapper;
import com.bank.dcp.monitoring.source.repository.MeasurementSourceRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Slf4j
public class CollectorSyncService {
    private final MeasurementSourceRepository sources;
    private final CollectorJobRepository jobs;
    private final EnergyMeasurementRepository measurements;
    private final CollectorJobMapper jobMapper;
    private final MeasurementSourceMapper sourceMapper;
    private final TelemetryCollector collector;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final com.bank.dcp.monitoring.kafka.MeasurementEventOutbox eventOutbox;

    public CollectorSyncService(MeasurementSourceRepository sources, CollectorJobRepository jobs,
            EnergyMeasurementRepository measurements, CollectorJobMapper jobMapper,
            MeasurementSourceMapper sourceMapper, TelemetryCollector collector, JdbcTemplate jdbc,
            PlatformTransactionManager manager, com.bank.dcp.monitoring.kafka.MeasurementEventOutbox eventOutbox) {
        this.eventOutbox=eventOutbox;
        this.sources=sources; this.jobs=jobs; this.measurements=measurements;
        this.jobMapper=jobMapper; this.sourceMapper=sourceMapper; this.collector=collector; this.jdbc=jdbc;
        transaction=new TransactionTemplate(manager);
        transaction.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private boolean acquire(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select pg_try_advisory_xact_lock(?)", Boolean.class,
                id.getMostSignificantBits() ^ id.getLeastSignificantBits()));
    }

    public CollectorJobResponse synchronize(UUID id, CollectorSyncRequest request, boolean scheduled) {
        Instant started = Instant.now();
        AtomicBoolean accepted = new AtomicBoolean();
        try {
            return transaction.execute(status -> {
                if (!acquire(id)) {
                    if (scheduled) return null;
                    throw new ResourceConflictException("Source collection is already running");
                }
                MeasurementSource source = sources.findForUpdate(id)
                        .orElseThrow(() -> new ResourceNotFoundException(Constants.ResourceNames.SOURCE, id));
                if (scheduled) {
                    if (!due(source, started)) return null;
                } else if (source.getStatus() != MeasurementSourceStatus.ACTIVE) {
                    throw new BusinessRuleViolationException(Constants.Messages.INACTIVE_SOURCE_SYNCHRONIZATION);
                }
                accepted.set(true);
                source.setLastAttemptAt(started);
                var job = jobMapper.createStarted(source, started);
                java.util.List<com.bank.dcp.monitoring.measurement.entity.EnergyMeasurement> collected;
                try {
                    collected = collector.collect(source, request == null || request.samplesPerServer() == null
                            ? Constants.Validation.DEFAULT_SAMPLES_PER_SERVER : request.samplesPerServer());
                } catch (RuntimeException exception) {
                    jobMapper.markFailed(job, Instant.now(), "Collector failed");
                    sourceMapper.recordSyncFailure(source, Instant.now(), "Collector failed");
                    return jobMapper.toResponse(jobs.saveAndFlush(job));
                }
                measurements.saveAllAndFlush(collected).forEach(eventOutbox::enqueue);
                jobMapper.markSucceeded(job, Instant.now(), collected.size());
                sourceMapper.recordSyncSuccess(source, Instant.now());
                return jobMapper.toResponse(jobs.saveAndFlush(job));
            });
        } catch (RuntimeException failure) {
            if (accepted.get()) {
                try {
                    transaction.executeWithoutResult(status -> {
                        var source = sources.findForUpdate(id).orElse(null);
                        if (source == null) return;
                        var job = jobMapper.createStarted(source, started);
                        jobMapper.markFailed(job, Instant.now(), "Measurement persistence failed");
                        jobs.saveAndFlush(job);
                        if (source.getLastAttemptAt() == null || !source.getLastAttemptAt().isAfter(started)) {
                            source.setLastAttemptAt(started);
                            if (source.getStatus() != MeasurementSourceStatus.INACTIVE)
                                sourceMapper.recordSyncFailure(source, Instant.now(), "Measurement persistence failed");
                        }
                    });
                } catch (RuntimeException recordingFailure) {
                    log.error("Unable to persist failed collector job for source {}", id, recordingFailure);
                }
            }
            throw failure;
        }
    }

    static boolean due(MeasurementSource source, Instant now) {
        return source.getType() == MeasurementSourceType.SIMULATOR
                && (source.getStatus() == MeasurementSourceStatus.ACTIVE || source.getStatus() == MeasurementSourceStatus.UNAVAILABLE)
                && (source.getLastAttemptAt() == null || !source.getLastAttemptAt()
                    .plusSeconds(source.getPollIntervalSec() == null ? 60 : source.getPollIntervalSec()).isAfter(now));
    }
}

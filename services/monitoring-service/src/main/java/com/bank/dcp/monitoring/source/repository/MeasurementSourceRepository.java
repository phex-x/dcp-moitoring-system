package com.bank.dcp.monitoring.source.repository;

import com.bank.dcp.monitoring.source.entity.MeasurementSource;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;
import java.util.Optional;

public interface MeasurementSourceRepository extends JpaRepository<MeasurementSource, UUID> {
    Optional<MeasurementSource> getMeasurementSourceById(UUID id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select s from MeasurementSource s where s.id = :id")
    Optional<MeasurementSource> findForUpdate(@org.springframework.data.repository.query.Param("id") UUID id);

    @org.springframework.data.jpa.repository.Query(value = """
        SELECT id FROM measurement_sources
        WHERE type = 'SIMULATOR' AND status IN ('ACTIVE','UNAVAILABLE')
          AND (last_attempt_at IS NULL OR last_attempt_at + COALESCE(poll_interval_sec,60) * interval '1 second' <= :now)
        ORDER BY last_attempt_at ASC NULLS FIRST, id ASC LIMIT :batchSize
        """, nativeQuery = true)
    java.util.List<UUID> findDue(@org.springframework.data.repository.query.Param("now") java.time.Instant now,
                                @org.springframework.data.repository.query.Param("batchSize") int batchSize);
}

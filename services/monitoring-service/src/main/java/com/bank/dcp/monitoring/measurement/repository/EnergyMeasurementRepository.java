package com.bank.dcp.monitoring.measurement.repository;

import com.bank.dcp.monitoring.measurement.entity.EnergyMeasurement;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface EnergyMeasurementRepository extends JpaRepository<EnergyMeasurement, UUID>, JpaSpecificationExecutor<EnergyMeasurement> {
    Optional<EnergyMeasurement> getEnergyMeasurementById(UUID id);
    List<EnergyMeasurement> findBySourceIdAndServerIdAndMeasuredAt(UUID sourceId, UUID serverId, Instant measuredAt);

    @Query(value = """
            WITH server_energy AS (
                SELECT measurement.server_id,
                       AVG(measurement.power_w) AS average_power_w,
                       SUM(COALESCE(measurement.energy_interval_kwh, 0)) AS energy_kwh
                FROM energy_measurements measurement
                JOIN servers server ON server.id = measurement.server_id
                JOIN racks rack ON rack.id = server.rack_id
                WHERE rack.data_center_id = :dataCenterId
                  AND measurement.measured_at >= :from
                  AND measurement.measured_at <= :to
                GROUP BY measurement.server_id
            )
            SELECT COALESCE(SUM(average_power_w), 0) AS "averagePowerW",
                   COALESCE(SUM(energy_kwh), 0) AS "energyKwh"
            FROM server_energy
            """, nativeQuery = true)
    DashboardAggregateProjection getDashboardAggregate(
            @Param("dataCenterId") UUID dataCenterId,
            @Param("from") Instant from,
            @Param("to") Instant to
    );

    @Query(value = """
            WITH server_buckets AS (
                SELECT measurement.server_id,
                       date_trunc(:interval, measurement.measured_at) AS bucket_timestamp,
                       AVG(measurement.power_w) AS average_power_w,
                       SUM(COALESCE(measurement.energy_interval_kwh, 0)) AS energy_kwh
                FROM energy_measurements measurement
                JOIN servers server ON server.id = measurement.server_id
                JOIN racks rack ON rack.id = server.rack_id
                WHERE rack.data_center_id = :dataCenterId
                  AND measurement.measured_at >= :from
                  AND measurement.measured_at <= :to
                GROUP BY measurement.server_id, date_trunc(:interval, measurement.measured_at)
            )
            SELECT bucket_timestamp AS "bucketTimestamp",
                   COALESCE(SUM(average_power_w), 0) AS "powerW",
                   COALESCE(SUM(energy_kwh), 0) AS "energyKwh"
            FROM server_buckets
            GROUP BY bucket_timestamp
            ORDER BY bucket_timestamp
            """, nativeQuery = true)
    List<DashboardSeriesProjection> getDashboardSeries(
            @Param("dataCenterId") UUID dataCenterId,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("interval") String interval
    );

    @Query(value = """
            SELECT server.id AS "serverId", server.hostname AS "serverName",
                   SUM(COALESCE(measurement.energy_interval_kwh, 0)) AS "energyKwh",
                   AVG(measurement.power_w) AS "avgPowerW", COUNT(*) AS "measurementCount"
            FROM energy_measurements measurement
            JOIN servers server ON server.id = measurement.server_id
            JOIN racks rack ON rack.id = server.rack_id
            WHERE rack.data_center_id = :dataCenterId
              AND measurement.measured_at >= :from AND measurement.measured_at <= :to
            GROUP BY server.id, server.hostname
            ORDER BY SUM(COALESCE(measurement.energy_interval_kwh, 0)) DESC NULLS LAST, server.id ASC
            LIMIT :limit
            """, nativeQuery = true)
    List<TopServerProjection> getTopServers(@Param("dataCenterId") UUID dataCenterId, @Param("from") Instant from,
                                              @Param("to") Instant to, @Param("limit") int limit);

    interface TopServerProjection {
        UUID getServerId();
        String getServerName();
        BigDecimal getEnergyKwh();
        BigDecimal getAvgPowerW();
        long getMeasurementCount();
    }

    interface DashboardAggregateProjection {
        BigDecimal getAveragePowerW();

        BigDecimal getEnergyKwh();
    }

    interface DashboardSeriesProjection {
        Instant getBucketTimestamp();

        BigDecimal getPowerW();

        BigDecimal getEnergyKwh();
    }
}

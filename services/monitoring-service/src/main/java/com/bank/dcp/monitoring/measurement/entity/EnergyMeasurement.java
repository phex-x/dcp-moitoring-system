package com.bank.dcp.monitoring.measurement.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import com.bank.dcp.monitoring.common.enums.MeasurementQualityStatus;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.UUID;
import com.bank.dcp.monitoring.server.entity.Server;
import com.bank.dcp.monitoring.source.entity.MeasurementSource;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@AllArgsConstructor
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name="energy_measurements")
public class EnergyMeasurement {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() { createdAt = Instant.now(); }
    @Column(name="measured_at", nullable = false)
    private Instant measuredAt;
    @Column(name="power_w")
    private BigDecimal powerW;
    @Column(name="energy_interval_kwh")
    private BigDecimal energyIntervalKwh;
    @Column(name="cpu_load_pct")
    private BigDecimal cpuLoadPct;
    @Column(name="memory_usage_pct")
    private BigDecimal memoryUsagePct;
    @Column(name="temperature_c")
    private BigDecimal temperatureC;
    @Enumerated(EnumType.STRING)
    @Column(name = "quality_status", length = 20, nullable = false)
    private MeasurementQualityStatus qualityStatus;
    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name="checksum", length = 64)
    private String checksum;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name="server_id", nullable = false)
    private Server server;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name="source_id", nullable = false)
    private MeasurementSource source;
}

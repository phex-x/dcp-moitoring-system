package com.bank.dcp.ecology.scoring;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public final class ScoringModels {
    private ScoringModels() {}
    public record Weights(BigDecimal volume, BigDecimal redundancy, BigDecimal freshness, BigDecimal quality) {}
    public record RecalculateRequest(UUID sourceId, Integer staleDays, UUID qualityProfileId,
            Instant periodStart, Instant periodEnd, Long volumeBudgetBytes, Weights weights,
            UUID costProfileId, UUID energyFactorId) {}
    public record CostProfileRequest(String name, String storageType, BigDecimal costPerGbMonth,
            String currency, String sourceReference, LocalDate validFrom, LocalDate validTo) {}
    public record EnergyFactorRequest(String name, BigDecimal energyKwhPerGbMonth,
            String sourceReference, LocalDate validFrom, LocalDate validTo) {}
}

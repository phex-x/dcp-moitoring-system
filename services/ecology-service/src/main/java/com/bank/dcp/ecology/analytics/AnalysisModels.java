package com.bank.dcp.ecology.analytics;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class AnalysisModels {
    private AnalysisModels() {}
    public record AnalysisRequest(UUID sourceId, Integer staleDays, UUID qualityProfileId) {}
    public record QualityProfileRequest(String name, List<String> requiredFields,
            List<String> requiredMetadataKeys, List<String> allowedDataTypes, Long maxSizeBytes) {}
    public record AnalysisSnapshot(UUID id, UUID sourceId, Instant createdAt, JsonNode document) {}
}

package com.bank.dcp.ecology.retention;

import java.util.UUID;

public final class RetentionModels {
    private RetentionModels() {}
    public record PolicyRequest(UUID sourceId, String name, String category, Integer retentionDays,
            Integer archiveAfterDays, Integer deleteAfterDays, Boolean approvalRequired, Boolean active) {}
    public record PolicyPatchRequest(String name, String category, Integer retentionDays,
            Integer archiveAfterDays, Integer deleteAfterDays, Boolean approvalRequired, Boolean active) {}
    public record EvaluationRequest(UUID policyId) {}
}

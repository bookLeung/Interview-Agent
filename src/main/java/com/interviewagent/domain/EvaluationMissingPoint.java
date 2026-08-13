package com.interviewagent.domain;

public record EvaluationMissingPoint(
        String missingPointId,
        String description,
        String capabilityId,
        String requirementRef
) {
    public EvaluationMissingPoint(String missingPointId, String description, String capabilityId) {
        this(missingPointId, description, capabilityId, null);
    }
}

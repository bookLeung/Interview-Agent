package com.interviewagent.domain;

import java.util.List;

/** Untrusted generator output. IDs, source, timestamps and hashes are intentionally absent. */
public record QuestionAssessmentPlanDraft(
        List<CriterionDraft> requiredCriteria,
        List<CriterionDraft> optionalDepthPoints
) {
    public QuestionAssessmentPlanDraft {
        requiredCriteria = List.copyOf(requiredCriteria);
        optionalDepthPoints = List.copyOf(optionalDepthPoints);
    }

    public record CriterionDraft(String description, String capabilityRef, SafeFocusDimension focusDimension) {
    }
}

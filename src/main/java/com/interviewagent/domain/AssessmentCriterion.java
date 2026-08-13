package com.interviewagent.domain;

public record AssessmentCriterion(
        String criterionId,
        String description,
        String capabilityRef,
        QuestionPurpose cuePurpose,
        SafeFocusDimension focusDimension,
        /** Persistence compatibility only; new bundles always store null. */
        String capabilityLabel
) {
}

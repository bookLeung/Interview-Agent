package com.interviewagent.domain;

import java.time.Instant;
import java.util.List;

/** Private evaluator-only plan, frozen before its question can be presented. */
public record QuestionAssessmentPlan(
        String assessmentPlanId,
        String questionId,
        AssessmentMode assessmentMode,
        List<String> capabilityIds,
        List<AssessmentCriterion> requiredCriteria,
        List<AssessmentCriterion> optionalDepthPoints,
        QuestionBundleSource source,
        QuestionOriginType originType,
        String originRef,
        int assessmentPolicyVersion,
        int planVersion,
        Instant frozenAt
) {
    public QuestionAssessmentPlan {
        capabilityIds = List.copyOf(capabilityIds);
        requiredCriteria = List.copyOf(requiredCriteria);
        optionalDepthPoints = List.copyOf(optionalDepthPoints);
    }

    public static QuestionAssessmentPlan legacyUnplanned(String questionId) {
        return new QuestionAssessmentPlan("legacy-unplanned:" + questionId, questionId,
                AssessmentMode.LEGACY_UNPLANNED, List.of(), List.of(), List.of(),
                QuestionBundleSource.SYSTEM_PREPARATION_TEMPLATE, QuestionOriginType.LEGACY_MIGRATED,
                "pre-migration", 0, 0, Instant.EPOCH);
    }
}

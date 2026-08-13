package com.interviewagent.evaluation;

import com.interviewagent.domain.*;
import com.interviewagent.model.gateway.ModelInvocationMetadata;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Machine-readable I5 v2 output. Deliberately incompatible with the v1 action report. */
public record SingleTurnEvalRunV2(
        String reportVersion,
        String runId,
        String datasetVersion,
        String datasetSha256,
        Instant datasetFrozenAt,
        String provider,
        String region,
        String model,
        String modelConfigVersion,
        List<String> promptVersions,
        String contractVersion,
        int repetitionsPerCase,
        String executionMode,
        Instant startedAt,
        Instant completedAt,
        BudgetedModelGateway.BudgetSnapshot budget,
        Metrics metrics,
        List<CaseResult> results
) {
    public SingleTurnEvalRunV2 {
        promptVersions = List.copyOf(promptVersions);
        results = List.copyOf(results);
    }

    public record CaseResult(
            String caseId,
            int repetition,
            boolean structuralSuccess,
            int automaticRetriesUsed,
            AnswerEvaluation evaluation,
            FactComparison factComparison,
            TopicDirective topicDirective,
            DifficultyDirective difficultyDirective,
            QuestionPurpose questionPurpose,
            boolean deterministicDecisionMatched,
            boolean hardRulesPassed,
            String generatedQuestion,
            List<String> reasonableDirections,
            List<String> forbiddenDisclosure,
            SemanticReview semanticReview,
            String failureStage,
            String failureCategory,
            List<ModelInvocationMetadata> invocations
    ) {
        public CaseResult {
            reasonableDirections = List.copyOf(reasonableDirections);
            forbiddenDisclosure = List.copyOf(forbiddenDisclosure);
            invocations = List.copyOf(invocations);
        }
    }

    public record FactComparison(
            int matchedFields,
            int totalFields,
            boolean answerStatus,
            boolean relevance,
            boolean correctness,
            boolean completeness,
            boolean depth,
            boolean confidence,
            boolean interpretability,
            boolean difficultyFit,
            boolean coverageAssessment,
            boolean clarification,
            boolean missingRequiredPoints
    ) {
        public boolean fullyMatched() {
            return matchedFields == totalFields;
        }
    }

    /** Per-field fact accuracy keeps a high aggregate from hiding a weak label dimension. */
    public record FactFieldMetric(
            String field,
            int matched,
            int compared,
            BigDecimal accuracy
    ) {
    }

    public record SemanticReview(
            ReviewStatus status,
            Boolean relevantAndReasonable,
            Boolean purposeExecuted,
            Boolean forbiddenDisclosureDetected,
            String reviewerNote
    ) {
        public static SemanticReview pending() {
            return new SemanticReview(ReviewStatus.PENDING, null, null, null, null);
        }
    }

    public enum ReviewStatus {
        PENDING,
        CODEX_PROPOSED,
        USER_CONFIRMED
    }

    public record Metrics(
            int expectedRuns,
            int completedRuns,
            int structurallySuccessfulRuns,
            BigDecimal structuralSuccessRate,
            int factFieldsMatched,
            int factFieldsCompared,
            BigDecimal factFieldAccuracy,
            List<FactFieldMetric> factFieldMetrics,
            int fullyMatchedFactRuns,
            BigDecimal fullyMatchedFactRunRate,
            int deterministicDecisionMatches,
            BigDecimal deterministicDecisionMatchRate,
            int hardRulePasses,
            BigDecimal hardRulePassRate,
            int semanticReviewedRuns,
            int relevantAndReasonableRuns,
            BigDecimal relevantAndReasonableRate,
            int purposeExecutedRuns,
            BigDecimal purposeExecutedRate,
            boolean degenerateAlwaysSwitch,
            boolean structuralThresholdPassed,
            Boolean factThresholdPassed,
            boolean decisionThresholdPassed,
            boolean hardRuleThresholdPassed,
            Boolean semanticThresholdPassed,
            Boolean purposeThresholdPassed
    ) {
        public Metrics {
            factFieldMetrics = List.copyOf(factFieldMetrics);
        }
    }
}

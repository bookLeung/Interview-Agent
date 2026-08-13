package com.interviewagent.domain;

import java.util.List;

public record AnswerEvaluation(
        AnswerStatus answerStatus,
        Relevance relevance,
        Correctness correctness,
        Completeness completeness,
        AnswerDepth depth,
        EvaluationConfidence confidence,
        CoverageAssessment coverageAssessment,
        List<EvaluationEvidence> evidence,
        List<EvaluationMissingPoint> missingPoints,
        List<String> contradictionIds,
        List<String> clarificationNeedIds,
        AnswerInterpretability interpretability,
        DifficultyFit difficultyFit,
        List<EvaluationClarificationNeed> clarificationNeeds
) {
    public AnswerEvaluation {
        evidence = evidence == null ? List.of() : List.copyOf(evidence);
        missingPoints = missingPoints == null ? List.of() : List.copyOf(missingPoints);
        contradictionIds = contradictionIds == null ? List.of() : List.copyOf(contradictionIds);
        clarificationNeedIds = clarificationNeedIds == null ? List.of() : List.copyOf(clarificationNeedIds);
        clarificationNeeds = clarificationNeeds == null
                ? legacyClarificationNeeds(clarificationNeedIds)
                : List.copyOf(clarificationNeeds);
        if (clarificationNeedIds.isEmpty() && !clarificationNeeds.isEmpty()) {
            clarificationNeedIds = clarificationNeeds.stream()
                    .map(EvaluationClarificationNeed::clarificationNeedId).toList();
        }
        if (interpretability == null) {
            interpretability = !clarificationNeeds.isEmpty()
                    ? AnswerInterpretability.AMBIGUOUS
                    : contradictionIds.isEmpty() ? AnswerInterpretability.CLEAR
                    : AnswerInterpretability.CONTRADICTORY;
        }
        if (difficultyFit == null) {
            difficultyFit = legacyDifficultyFit(answerStatus, correctness, completeness, depth);
        }
    }

    public AnswerEvaluation(
            AnswerStatus answerStatus,
            Relevance relevance,
            Correctness correctness,
            Completeness completeness,
            AnswerDepth depth,
            EvaluationConfidence confidence,
            CoverageAssessment coverageAssessment,
            List<EvaluationEvidence> evidence,
            List<EvaluationMissingPoint> missingPoints,
            List<String> contradictionIds,
            List<String> clarificationNeedIds
    ) {
        this(answerStatus, relevance, correctness, completeness, depth, confidence, coverageAssessment,
                evidence, missingPoints, contradictionIds, clarificationNeedIds, null, null, null);
    }

    public List<EvaluationMissingPoint> missingRequiredPoints() {
        return missingPoints;
    }

    public boolean hasBlockingClarificationNeed() {
        return clarificationNeeds.stream()
                .anyMatch(need -> need.judgmentImpact() == ClarificationJudgmentImpact.BLOCKS_EVALUATION);
    }

    public static AnswerEvaluation skipped() {
        return new AnswerEvaluation(
                AnswerStatus.SKIPPED,
                Relevance.UNKNOWN,
                Correctness.UNKNOWN,
                Completeness.UNKNOWN,
                AnswerDepth.UNKNOWN,
                EvaluationConfidence.HIGH,
                CoverageAssessment.INSUFFICIENT,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                AnswerInterpretability.CLEAR,
                DifficultyFit.UNKNOWN,
                List.of()
        );
    }

    private static List<EvaluationClarificationNeed> legacyClarificationNeeds(List<String> ids) {
        return ids.stream()
                .map(id -> new EvaluationClarificationNeed(
                        id, null, "legacy clarification need", ClarificationJudgmentImpact.BLOCKS_EVALUATION))
                .toList();
    }

    private static DifficultyFit legacyDifficultyFit(AnswerStatus status, Correctness correctness,
                                                     Completeness completeness, AnswerDepth depth) {
        if (status == AnswerStatus.DO_NOT_KNOW
                || correctness == Correctness.INCORRECT
                || completeness == Completeness.INSUFFICIENT) {
            return DifficultyFit.NEEDS_PREREQUISITE_CHECK;
        }
        if (status == AnswerStatus.SKIPPED || correctness == Correctness.UNKNOWN
                || completeness == Completeness.UNKNOWN || depth == AnswerDepth.UNKNOWN) {
            return DifficultyFit.UNKNOWN;
        }
        return DifficultyFit.AT_LEVEL;
    }
}

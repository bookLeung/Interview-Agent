package com.interviewagent.evaluation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class SingleTurnSemanticReviewMergerV2 {
    public SingleTurnEvalRunV2 apply(SingleTurnEvalRunV2 run, SemanticReviewFileV2 reviewFile) {
        if (!"2.0".equals(reviewFile.reportVersion()) || !run.runId().equals(reviewFile.runId())) {
            throw new IllegalArgumentException("v2 semantic review identity does not match evaluation run");
        }
        if (reviewFile.status() == SingleTurnEvalRunV2.ReviewStatus.PENDING
                || reviewFile.reviewer() == null || reviewFile.reviewer().isBlank()) {
            throw new IllegalArgumentException("v2 semantic review requires a reviewer and completed status");
        }
        Map<Key, SemanticReviewFileV2.Entry> reviews = new HashMap<>();
        for (SemanticReviewFileV2.Entry entry : reviewFile.reviews()) {
            Key key = new Key(entry.caseId(), entry.repetition());
            if (reviews.put(key, entry) != null) {
                throw new IllegalArgumentException("duplicate v2 semantic review: " + key);
            }
        }
        List<SingleTurnEvalRunV2.CaseResult> results = run.results().stream().map(result -> {
            if (!result.structuralSuccess()) {
                return result;
            }
            SemanticReviewFileV2.Entry review =
                    reviews.remove(new Key(result.caseId(), result.repetition()));
            if (review == null) {
                throw new IllegalArgumentException("missing v2 semantic review for "
                        + result.caseId() + " repetition " + result.repetition());
            }
            return new SingleTurnEvalRunV2.CaseResult(
                    result.caseId(), result.repetition(), result.structuralSuccess(),
                    result.automaticRetriesUsed(), result.evaluation(), result.factComparison(),
                    result.topicDirective(), result.difficultyDirective(), result.questionPurpose(),
                    result.deterministicDecisionMatched(), result.hardRulesPassed(),
                    result.generatedQuestion(), result.reasonableDirections(), result.forbiddenDisclosure(),
                    new SingleTurnEvalRunV2.SemanticReview(
                            reviewFile.status(), review.relevantAndReasonable(),
                            review.purposeExecuted(), review.forbiddenDisclosureDetected(), review.note()),
                    result.failureStage(), result.failureCategory(), result.invocations());
        }).toList();
        if (!reviews.isEmpty()) {
            throw new IllegalArgumentException(
                    "v2 semantic review contains unknown case repetitions: " + reviews.keySet());
        }
        return new SingleTurnEvalRunV2(
                run.reportVersion(), run.runId(), run.datasetVersion(), run.datasetSha256(),
                run.datasetFrozenAt(), run.provider(), run.region(), run.model(), run.modelConfigVersion(),
                run.promptVersions(), run.contractVersion(), run.repetitionsPerCase(), run.executionMode(),
                run.startedAt(), run.completedAt(), run.budget(),
                SingleTurnEvalMetricsV2.calculate(run.metrics().expectedRuns(), results), results);
    }

    private record Key(String caseId, int repetition) {
    }
}

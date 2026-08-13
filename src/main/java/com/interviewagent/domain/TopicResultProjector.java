package com.interviewagent.domain;

import java.util.List;

public final class TopicResultProjector {

    public TopicOutcome project(List<TurnRecord> topicTurns, boolean systemFailure) {
        if (topicTurns.isEmpty()) {
            throw new DomainRuleViolation("cannot close a topic without a resolved turn");
        }
        List<AnswerEvaluation> evaluations = topicTurns.stream().map(TurnRecord::evaluation).toList();
        AnswerEvaluation latest = evaluations.getLast();

        TopicResult result;
        if (systemFailure || latest.confidence() == EvaluationConfidence.LOW
                || latest.coverageAssessment() == CoverageAssessment.UNKNOWN) {
            result = TopicResult.UNABLE_TO_ASSESS;
        } else if (evaluations.stream().allMatch(this::isUnanswered)) {
            result = TopicResult.UNANSWERED;
        } else if (evaluations.stream().anyMatch(evaluation -> evaluation.correctness() == Correctness.INCORRECT)
                || topicTurns.stream().anyMatch(this::failedAtBasicDifficulty)) {
            result = TopicResult.NEEDS_IMPROVEMENT;
        } else if (isStrong(topicTurns, latest)) {
            result = TopicResult.STRONG;
        } else {
            result = TopicResult.INCOMPLETE;
        }

        List<String> questionIds = topicTurns.stream().map(turn -> turn.question().questionId()).distinct().toList();
        List<String> evidenceRefs = evaluations.stream().flatMap(evaluation -> evaluation.evidence().stream())
                .map(EvaluationEvidence::evidenceId).distinct().toList();
        List<String> unresolved = latest.missingPoints().stream()
                .map(EvaluationMissingPoint::missingPointId).distinct().toList();
        return new TopicOutcome(result, questionIds, evidenceRefs, unresolved);
    }

    private boolean isUnanswered(AnswerEvaluation evaluation) {
        return evaluation.answerStatus() == AnswerStatus.SKIPPED
                || evaluation.answerStatus() == AnswerStatus.DO_NOT_KNOW;
    }

    private boolean failedAtBasicDifficulty(TurnRecord turn) {
        return turn.question().difficulty() == Difficulty.BASIC
                && turn.evaluation().correctness() != Correctness.CORRECT
                && turn.evaluation().correctness() != Correctness.MOSTLY_CORRECT
                && !isUnanswered(turn.evaluation());
    }

    private boolean isStrong(List<TurnRecord> turns, AnswerEvaluation latest) {
        boolean answeredFollowUp = turns.stream().anyMatch(turn -> turn.question().questionKind() == QuestionKind.DYNAMIC_FOLLOW_UP);
        boolean mediumOrHigher = turns.stream().anyMatch(turn -> turn.question().difficulty() != Difficulty.BASIC);
        return answeredFollowUp
                && mediumOrHigher
                && (latest.correctness() == Correctness.CORRECT || latest.correctness() == Correctness.MOSTLY_CORRECT)
                && latest.completeness() == Completeness.COMPLETE
                && latest.confidence() != EvaluationConfidence.LOW;
    }
}

package com.interviewagent.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TopicResultProjectorTest {
    private final TopicResultProjector projector = new TopicResultProjector();

    @Test
    void conflictPriorityIsUnableThenUnansweredThenNeedsImprovementThenStrongThenIncomplete() {
        assertThat(projector.project(List.of(turn(1, Difficulty.INTERMEDIATE,
                InterviewTestData.lowConfidence())), false).result()).isEqualTo(TopicResult.UNABLE_TO_ASSESS);

        assertThat(projector.project(List.of(turn(1, Difficulty.INTERMEDIATE,
                AnswerEvaluation.skipped())), false).result()).isEqualTo(TopicResult.UNANSWERED);

        assertThat(projector.project(List.of(turn(1, Difficulty.BASIC,
                InterviewTestData.incorrect())), false).result()).isEqualTo(TopicResult.NEEDS_IMPROVEMENT);

        assertThat(projector.project(List.of(
                turn(1, Difficulty.INTERMEDIATE, InterviewTestData.partial()),
                turn(2, Difficulty.ADVANCED, InterviewTestData.complete())), false).result())
                .isEqualTo(TopicResult.STRONG);

        assertThat(projector.project(List.of(turn(1, Difficulty.INTERMEDIATE,
                InterviewTestData.partial())), false).result()).isEqualTo(TopicResult.INCOMPLETE);
    }

    @Test
    void outcomeReferencesQuestionsEvidenceAndLatestMissingPoints() {
        AnswerEvaluation evaluation = new AnswerEvaluation(
                AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.MOSTLY_CORRECT,
                Completeness.PARTIAL, AnswerDepth.SHALLOW, EvaluationConfidence.HIGH,
                CoverageAssessment.INSUFFICIENT,
                List.of(new EvaluationEvidence("evidence-001", "回答片段")),
                List.of(new EvaluationMissingPoint("missing-001", "缺失点", "java.language")),
                List.of(), List.of());

        TopicOutcome outcome = projector.project(List.of(turn(1, Difficulty.INTERMEDIATE, evaluation)), false);

        assertThat(outcome.questionIds()).containsExactly("question-result-1");
        assertThat(outcome.answerEvidenceRefs()).containsExactly("evidence-001");
        assertThat(outcome.unresolvedMissingPointIds()).containsExactly("missing-001");
    }

    private TurnRecord turn(int sequence, Difficulty difficulty, AnswerEvaluation evaluation) {
        InterviewQuestion question = new InterviewQuestion("question-result-" + sequence,
                "主题结果测试问题" + sequence + "？",
                sequence == 1 ? QuestionKind.MAIN : QuestionKind.DYNAMIC_FOLLOW_UP,
                sequence == 1 ? QuestionTrigger.INTERVIEW_START : QuestionTrigger.DEEPEN,
                "topic-001", difficulty, List.of("focus"), List.of("source"));
        InterviewAnswer answer = evaluation.answerStatus() == AnswerStatus.SKIPPED
                ? InterviewAnswer.skipped("answer-result-" + sequence, question.questionId())
                : InterviewAnswer.text("answer-result-" + sequence, question.questionId(), "回答片段");
        return new TurnRecord("topic-001", question, answer, evaluation,
                InterviewTestData.suggestion(DynamicAction.SWITCH_TOPIC), null);
    }
}

package com.interviewagent.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewEngineActionPathTest {
    private final InterviewEngine engine = new InterviewEngine();
    private final DecisionPolicy policy = new DecisionPolicy();

    @Test
    void everyApprovedQuestionPurposeHasAnEngineLevelPath() {
        List<PathCase> cases = List.of(
                new PathCase(InterviewTestData.ambiguous(), QuestionPurpose.CLARIFY_MEANING,
                        DynamicAction.CLARIFY, Difficulty.INTERMEDIATE),
                new PathCase(InterviewTestData.partial(), QuestionPurpose.FILL_REQUIRED_GAP,
                        DynamicAction.FOLLOW_UP, Difficulty.INTERMEDIATE),
                new PathCase(InterviewTestData.completeNeedsMoreCoverage(), QuestionPurpose.ADD_CONSTRAINT,
                        DynamicAction.DEEPEN, Difficulty.ADVANCED),
                new PathCase(InterviewTestData.incorrect(), QuestionPurpose.CHECK_PREREQUISITE,
                        DynamicAction.SIMPLIFY, Difficulty.BASIC),
                new PathCase(InterviewTestData.offTopic(), QuestionPurpose.REFOCUS_TOPIC,
                        DynamicAction.CLARIFY, Difficulty.INTERMEDIATE)
        );

        for (PathCase path : cases) {
            InterviewSession started = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
            InterviewSession accepted = engine.acceptAnswer(
                    started, "answer-action", "question-001", "动作路径回答");
            FinalActionDecision preview = policy.decide(InterviewTestData.context(accepted), path.evaluation());
            InterviewQuestion next = InterviewTestData.nextQuestion(accepted, preview, 2);

            InterviewSession resolved = engine.resolveAcceptedAnswer(accepted, path.evaluation(), next);
            TurnRecord turn = resolved.turns().getLast();

            assertThat(turn.decision().questionPurpose()).isEqualTo(path.purpose());
            assertThat(turn.decision().legacyAction()).isEqualTo(path.legacyAction());
            assertThat(turn.suggestion().source()).isEqualTo(LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
            assertThat(resolved.currentTopicIndex()).isZero();
            assertThat(resolved.currentTopic().followUpCount()).isEqualTo(1);
            assertThat(resolved.currentQuestion().trigger().name()).isEqualTo(path.purpose().name());
            assertThat(resolved.currentTopic().difficulty()).isEqualTo(path.expectedDifficulty());
        }
    }

    @Test
    void sufficientCoverageSwitchesThroughTheEngine() {
        InterviewSession started = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        InterviewSession accepted = engine.acceptAnswer(
                started, "answer-switch", "question-001", "完整回答");
        FinalActionDecision preview = policy.decide(
                InterviewTestData.context(accepted), InterviewTestData.complete());

        InterviewSession resolved = engine.resolveAcceptedAnswer(
                accepted, InterviewTestData.complete(),
                InterviewTestData.nextQuestion(accepted, preview, 2));

        assertThat(resolved.turns().getLast().decision().topicDirective())
                .isEqualTo(TopicDirective.SWITCH_TOPIC);
        assertThat(resolved.currentTopicIndex()).isEqualTo(1);
        assertThat(resolved.currentQuestion().questionKind()).isEqualTo(QuestionKind.MAIN);
    }

    private record PathCase(AnswerEvaluation evaluation, QuestionPurpose purpose,
                            DynamicAction legacyAction, Difficulty expectedDifficulty) {
    }
}

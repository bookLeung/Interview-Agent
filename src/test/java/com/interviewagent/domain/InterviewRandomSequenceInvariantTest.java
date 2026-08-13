package com.interviewagent.domain;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewRandomSequenceInvariantTest {
    private final InterviewEngine engine = new InterviewEngine();
    private final DecisionPolicy policy = new DecisionPolicy();
    private final InterviewInvariantChecker checker = new InterviewInvariantChecker();
    private final List<AnswerEvaluation> evaluations = List.of(
            InterviewTestData.complete(), InterviewTestData.partial(), InterviewTestData.incorrect(),
            InterviewTestData.doNotKnow(), InterviewTestData.offTopic(), InterviewTestData.lowConfidence());

    @Test
    void deterministicInvariantsSurviveRandomCommandSequences() {
        for (int seed = 0; seed < 200; seed++) {
            Random random = new Random(seed);
            InterviewSession session = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
            int sequence = 1;
            assertThat(checker.validate(session)).as("seed %s start", seed).isEmpty();

            while (session.sessionStatus() == SessionStatus.IN_PROGRESS) {
                if (random.nextInt(10) == 0) {
                    FinalActionDecision preview = policy.decide(InterviewTestData.context(session),
                            AnswerEvaluation.skipped(), ActionSuggestion.skipped());
                    InterviewQuestion next = preview.endInterview() ? null
                            : InterviewTestData.nextQuestion(session, preview, sequence + 1);
                    session = engine.skip(session, "random-answer-" + seed + "-" + sequence,
                            session.currentQuestion().questionId(), next);
                } else {
                    AnswerEvaluation evaluation = evaluations.get(random.nextInt(evaluations.size()));
                    DynamicAction suggested = DynamicAction.values()[random.nextInt(DynamicAction.values().length)];
                    ActionSuggestion suggestion = InterviewTestData.suggestion(suggested);
                    InterviewSession accepted = engine.acceptAnswer(session,
                            "random-answer-" + seed + "-" + sequence,
                            session.currentQuestion().questionId(), "随机回答内容" + seed + "-" + sequence);
                    assertThat(checker.validate(accepted)).as("seed %s accepted %s", seed, sequence).isEmpty();
                    FinalActionDecision preview = policy.decide(InterviewTestData.context(accepted),
                            evaluation, suggestion);
                    InterviewQuestion next = preview.endInterview() ? null
                            : InterviewTestData.nextQuestion(accepted, preview, sequence + 1);
                    session = engine.resolveAcceptedAnswer(accepted, evaluation, suggestion, next);
                }
                assertThat(checker.validate(session)).as("seed %s step %s", seed, sequence).isEmpty();
                assertThat(session.totalQuestionCount()).isLessThanOrEqualTo(InterviewLimits.MAX_QUESTIONS_PER_INTERVIEW);
                assertThat(session.topics()).allMatch(topic -> topic.questionCount() <= 3
                        && topic.followUpCount() <= 2);
                sequence++;
                assertThat(sequence).as("random sequence must reach a terminal state").isLessThanOrEqualTo(13);
            }

            assertThat(session.sessionStatus()).isIn(SessionStatus.COMPLETED);
            assertThat(session.currentQuestion()).isNull();
        }
    }
}

package com.interviewagent.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewEngineLimitOverrideTest {
    private final InterviewEngine engine = new InterviewEngine();
    private final DecisionPolicy policy = new DecisionPolicy();

    @Test
    void thirdAnsweredQuestionForcesSwitchInsteadOfPublishingFourthQuestionInTopic() {
        InterviewSession session = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        session = resolveDynamic(session, 1, InterviewTestData.partial());
        session = resolveDynamic(session, 2, InterviewTestData.completeNeedsMoreCoverage());
        assertThat(session.currentTopic().questionCount()).isEqualTo(3);

        InterviewSession accepted = engine.acceptAnswer(session, "answer-limit-3",
                session.currentQuestion().questionId(), "第三个回答");
        FinalActionDecision preview = policy.decide(InterviewTestData.context(accepted),
                InterviewTestData.complete());
        InterviewSession switched = engine.resolveAcceptedAnswer(accepted, InterviewTestData.complete(),
                InterviewTestData.nextQuestion(accepted, preview, 4));

        assertThat(switched.turns().getLast().decision().finalAction()).isEqualTo(DynamicAction.SWITCH_TOPIC);
        assertThat(switched.turns().getLast().decision().overrideReasonCode())
                .isEqualTo(com.interviewagent.audit.ReasonCode.TOPIC_FOLLOW_UP_LIMIT_REACHED);
        assertThat(switched.topics().getFirst().questionCount()).isEqualTo(3);
        assertThat(switched.currentTopicIndex()).isEqualTo(1);
    }

    private InterviewSession resolveDynamic(InterviewSession session, int sequence, AnswerEvaluation evaluation) {
        InterviewSession accepted = engine.acceptAnswer(session, "answer-limit-" + sequence,
                session.currentQuestion().questionId(), "回答" + sequence);
        FinalActionDecision preview = policy.decide(InterviewTestData.context(accepted),
                evaluation);
        return engine.resolveAcceptedAnswer(accepted, evaluation,
                InterviewTestData.nextQuestion(accepted, preview, sequence + 1));
    }
}

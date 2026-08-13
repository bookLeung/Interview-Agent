package com.interviewagent.domain;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InterviewEngineTest {
    private final InterviewEngine engine = new InterviewEngine();
    private final DecisionPolicy policy = new DecisionPolicy();
    private final InterviewInvariantChecker invariants = new InterviewInvariantChecker();

    @Test
    void startsAcceptsResolvesSwitchesAndClosesTopic() {
        InterviewSession ready = InterviewTestData.ready(engine);
        InterviewSession started = engine.start(ready, InterviewTestData.firstQuestion());
        InterviewSession accepted = engine.acceptAnswer(started, "answer-001", "question-001", "方向正确但不完整");
        FinalActionDecision followDecision = policy.decide(InterviewTestData.context(accepted),
                InterviewTestData.partial());
        InterviewSession followed = engine.resolveAcceptedAnswer(accepted, InterviewTestData.partial(),
                InterviewTestData.nextQuestion(accepted, followDecision, 2));

        assertThat(ready.sessionStatus()).isEqualTo(SessionStatus.READY);
        assertThat(started.sessionVersion()).isEqualTo(2);
        assertThat(accepted.turnStatus()).isEqualTo(TurnStatus.ANSWER_ACCEPTED);
        assertThat(accepted.currentQuestion()).isEqualTo(started.currentQuestion());
        assertThat(followed.turnStatus()).isEqualTo(TurnStatus.AWAITING_ANSWER);
        assertThat(followed.currentTopic().questionCount()).isEqualTo(2);
        assertThat(followed.currentTopic().followUpCount()).isEqualTo(1);
        assertThat(followed.totalQuestionCount()).isEqualTo(2);

        InterviewSession secondAccepted = engine.acceptAnswer(followed, "answer-002", "question-2", "回答完整");
        FinalActionDecision switchDecision = policy.decide(InterviewTestData.context(secondAccepted),
                InterviewTestData.complete());
        InterviewSession switched = engine.resolveAcceptedAnswer(secondAccepted, InterviewTestData.complete(),
                InterviewTestData.nextQuestion(secondAccepted, switchDecision, 3));

        assertThat(switched.currentTopicIndex()).isEqualTo(1);
        assertThat(switched.currentQuestion().questionKind()).isEqualTo(QuestionKind.MAIN);
        assertThat(switched.topics().getFirst().closed()).isTrue();
        assertThat(switched.topics().getFirst().outcome().result()).isEqualTo(TopicResult.STRONG);
        assertThat(invariants.validate(switched)).isEmpty();
    }

    @Test
    void skipBypassesEvaluationAndDirectlySwitchesTopic() {
        InterviewSession started = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        FinalActionDecision preview = policy.decide(InterviewTestData.context(started), AnswerEvaluation.skipped());

        InterviewSession switched = engine.skip(started, "answer-skip-001", "question-001",
                InterviewTestData.nextQuestion(started, preview, 2));

        TurnRecord turn = switched.turns().getFirst();
        assertThat(turn.answer().submissionType()).isEqualTo(AnswerSubmissionType.SKIPPED);
        assertThat(turn.evaluation().answerStatus()).isEqualTo(AnswerStatus.SKIPPED);
        assertThat(turn.decision().finalAction()).isEqualTo(DynamicAction.SWITCH_TOPIC);
        assertThat(turn.decision().overrideReasonCode()).isEqualTo(com.interviewagent.audit.ReasonCode.SKIPPED_BY_CANDIDATE);
        assertThat(switched.topics().getFirst().outcome().result()).isEqualTo(TopicResult.UNANSWERED);
        assertThat(switched.currentTopicIndex()).isEqualTo(1);
    }

    @Test
    void invalidGeneratedQuestionDoesNotAdvanceAcceptedSnapshot() {
        InterviewSession started = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        InterviewSession accepted = engine.acceptAnswer(started, "answer-001", "question-001", "回答内容");
        FinalActionDecision decision = policy.decide(InterviewTestData.context(accepted),
                InterviewTestData.partial());
        InterviewQuestion valid = InterviewTestData.nextQuestion(accepted, decision, 2);
        InterviewQuestion duplicate = new InterviewQuestion("question-001", valid.questionText(), valid.questionKind(),
                valid.trigger(), valid.topicId(), valid.difficulty(), valid.focusRefs(), valid.sourceRefs());

        assertThatThrownBy(() -> engine.resolveAcceptedAnswer(accepted, InterviewTestData.partial(), duplicate))
                .isInstanceOf(DomainRuleViolation.class);

        assertThat(accepted.sessionVersion()).isEqualTo(3);
        assertThat(accepted.turnStatus()).isEqualTo(TurnStatus.ANSWER_ACCEPTED);
        assertThat(accepted.totalQuestionCount()).isEqualTo(1);
        assertThat(accepted.turns()).isEmpty();
    }

    @Test
    void onlyOneAnswerCanBeAcceptedForCurrentQuestion() {
        InterviewSession started = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        InterviewSession accepted = engine.acceptAnswer(started, "answer-001", "question-001", "回答内容");

        assertThatThrownBy(() -> engine.acceptAnswer(accepted, "answer-002", "question-001", "第二次回答"))
                .isInstanceOf(DomainRuleViolation.class);
        assertThat(accepted.pendingAnswer().answerId()).isEqualTo("answer-001");
    }

    @Test
    void questionCapsAndReservedBudgetHoldAcrossAFullSequence() {
        InterviewSession session = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        int sequence = 1;

        session = resolve(session, sequence++, InterviewTestData.partial());
        session = resolve(session, sequence++, InterviewTestData.completeNeedsMoreCoverage());
        session = resolve(session, sequence++, InterviewTestData.complete());
        session = resolve(session, sequence++, InterviewTestData.partial());
        session = resolve(session, sequence++, InterviewTestData.completeNeedsMoreCoverage());
        session = resolve(session, sequence++, InterviewTestData.complete());
        session = resolve(session, sequence++, InterviewTestData.partial());
        session = resolve(session, sequence++, InterviewTestData.completeNeedsMoreCoverage());
        session = resolve(session, sequence++, InterviewTestData.complete());
        session = resolve(session, sequence++, InterviewTestData.partial());

        InterviewSession beforeReservedSwitch = session;
        session = resolve(session, sequence++, InterviewTestData.completeNeedsMoreCoverage());
        assertThat(beforeReservedSwitch.totalQuestionCount()).isEqualTo(11);
        assertThat(session.totalQuestionCount()).isEqualTo(12);
        assertThat(session.currentTopicIndex()).isEqualTo(4);
        assertThat(session.turns().getLast().decision().overrideReasonCode())
                .isEqualTo(com.interviewagent.audit.ReasonCode.QUESTION_BUDGET_RESERVED);

        session = resolve(session, sequence, InterviewTestData.completeNeedsMoreCoverage());

        assertThat(session.sessionStatus()).isEqualTo(SessionStatus.COMPLETED);
        assertThat(session.endReason()).isEqualTo(InterviewEndReason.QUESTION_LIMIT_REACHED);
        assertThat(session.totalQuestionCount()).isEqualTo(12);
        assertThat(session.currentQuestion()).isNull();
        assertThat(session.topics().stream().map(TopicProgress::questionCount)).containsExactly(3, 3, 3, 2, 1);
        assertThat(session.topics()).allMatch(topic -> topic.questionCount() <= 3 && topic.followUpCount() <= 2);
        assertThat(invariants.validate(session)).isEmpty();
    }

    @Test
    void terminateAndFailedAreReadOnlyTerminalStates() {
        InterviewSession started = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        InterviewSession terminated = engine.terminate(started);
        InterviewSession failed = engine.markFailedAfterRetryExhaustion(started);

        assertThat(terminated.sessionStatus()).isEqualTo(SessionStatus.TERMINATED);
        assertThat(terminated.endReason()).isEqualTo(InterviewEndReason.USER_TERMINATED);
        assertThat(failed.sessionStatus()).isEqualTo(SessionStatus.FAILED);
        assertThat(failed.endReason()).isEqualTo(InterviewEndReason.SYSTEM_FAILURE);
        assertThatThrownBy(() -> engine.acceptAnswer(terminated, "answer-x", "question-001", "回答"))
                .isInstanceOf(DomainRuleViolation.class);
        assertThatThrownBy(() -> engine.markFailedAfterRetryExhaustion(failed)).isInstanceOf(DomainRuleViolation.class);
    }

    @Test
    void acceptedAnswerCannotBeCancelledByTermination() {
        InterviewSession started = engine.start(InterviewTestData.ready(engine), InterviewTestData.firstQuestion());
        InterviewSession accepted = engine.acceptAnswer(started, "answer-accepted", "question-001", "已经提交的回答");

        assertThatThrownBy(() -> engine.terminate(accepted)).isInstanceOf(DomainRuleViolation.class);
        assertThat(accepted.turnStatus()).isEqualTo(TurnStatus.ANSWER_ACCEPTED);
    }

    @Test
    void rejectsMalformedPlanAndLeakingOrCompoundQuestion() {
        InterviewPlanDefinition shortPlan = new InterviewPlanDefinition("plan-short", 1,
                InterviewTestData.plan().topics().subList(0, 4));
        assertThatThrownBy(() -> engine.createReady("session", "profile", shortPlan))
                .isInstanceOf(DomainRuleViolation.class);

        InterviewSession ready = InterviewTestData.ready(engine);
        InterviewQuestion leaking = new InterviewQuestion("question-leak", "正确答案是什么？你还能补充吗？",
                QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START, "topic-001", Difficulty.INTERMEDIATE,
                List.of("focus"), List.of("source"));
        assertThatThrownBy(() -> engine.start(ready, leaking)).isInstanceOf(DomainRuleViolation.class);
    }

    private InterviewSession resolve(InterviewSession session, int sequence, AnswerEvaluation evaluation) {
        InterviewSession accepted = engine.acceptAnswer(session, "answer-" + sequence,
                session.currentQuestion().questionId(), "回答内容" + sequence);
        FinalActionDecision decision = policy.decide(InterviewTestData.context(accepted), evaluation);
        InterviewQuestion next = decision.endInterview() ? null
                : InterviewTestData.nextQuestion(accepted, decision, sequence + 1);
        return engine.resolveAcceptedAnswer(accepted, evaluation, next);
    }
}

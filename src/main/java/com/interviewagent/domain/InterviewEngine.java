package com.interviewagent.domain;

import com.interviewagent.audit.ReasonCode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

public final class InterviewEngine {
    private final DecisionPolicy decisionPolicy;
    private final QuestionPolicy questionPolicy;
    private final TopicResultProjector topicResultProjector;
    private final InterviewInvariantChecker invariantChecker;

    public InterviewEngine() {
        this(new DecisionPolicy(), new QuestionPolicy(), new TopicResultProjector(), new InterviewInvariantChecker());
    }

    public InterviewEngine(DecisionPolicy decisionPolicy, QuestionPolicy questionPolicy,
                           TopicResultProjector topicResultProjector,
                           InterviewInvariantChecker invariantChecker) {
        this.decisionPolicy = decisionPolicy;
        this.questionPolicy = questionPolicy;
        this.topicResultProjector = topicResultProjector;
        this.invariantChecker = invariantChecker;
    }

    public InterviewSession createPreparing(String sessionId) {
        require(validId(sessionId), "sessionId is required and must not exceed 64 characters");
        InterviewSession preparing = new InterviewSession(
                sessionId, null, null, 1, SessionStatus.PREPARING, TurnStatus.RESOLVED,
                List.of(), -1, null, null, List.of(), 0, null
        );
        invariantChecker.requireValid(preparing);
        return preparing;
    }

    public InterviewSession completePreparation(InterviewSession session, String profileId,
                                                InterviewPlanDefinition plan) {
        require(session.sessionStatus() == SessionStatus.PREPARING,
                "only PREPARING session can complete preparation");
        validatePlan(plan);
        require(validId(profileId), "profileId is required and must not exceed 64 characters");
        List<TopicProgress> topics = plan.topics().stream().map(TopicProgress::notStarted).toList();
        InterviewSession ready = new InterviewSession(
                session.sessionId(), profileId, plan, session.sessionVersion() + 1,
                SessionStatus.READY, TurnStatus.RESOLVED, topics, -1,
                null, null, List.of(), 0, null
        );
        invariantChecker.requireValid(ready);
        return ready;
    }

    public InterviewSession createReady(String sessionId, String profileId, InterviewPlanDefinition plan) {
        validatePlan(plan);
        require(validId(sessionId), "sessionId is required and must not exceed 64 characters");
        require(validId(profileId), "profileId is required and must not exceed 64 characters");
        List<TopicProgress> topics = plan.topics().stream().map(TopicProgress::notStarted).toList();
        InterviewSession ready = new InterviewSession(
                sessionId, profileId, plan, 1, SessionStatus.READY, TurnStatus.RESOLVED,
                topics, -1, null, null, List.of(), 0, null
        );
        invariantChecker.requireValid(ready);
        return ready;
    }

    public InterviewSession start(InterviewSession session, InterviewQuestion firstQuestion) {
        require(session.sessionStatus() == SessionStatus.READY, "only READY session can start");
        questionPolicy.validateStartQuestion(session, firstQuestion);
        List<TopicProgress> topics = replace(session.topics(), 0, session.topics().getFirst().start());
        InterviewSession started = new InterviewSession(
                session.sessionId(), session.profileId(), session.plan(), session.sessionVersion() + 1,
                SessionStatus.IN_PROGRESS, TurnStatus.AWAITING_ANSWER, topics, 0,
                firstQuestion, null, session.turns(), 1, null
        );
        invariantChecker.requireValid(started);
        return started;
    }

    public InterviewSession acceptAnswer(InterviewSession session, String answerId,
                                         String questionId, String answerText) {
        requireAwaitingAnswer(session);
        require(session.currentQuestion().questionId().equals(questionId), "answer must reference current question");
        require(validId(answerId), "answerId is required and must not exceed 64 characters");
        require(answerText != null && !answerText.isBlank(), "text answer must not be blank");
        require(answerText.length() <= InterviewLimits.MAX_ANSWER_LENGTH, "text answer exceeds 4000 characters");
        require(session.turns().stream().noneMatch(turn -> turn.answer().answerId().equals(answerId)),
                "answerId already exists");

        InterviewSession accepted = new InterviewSession(
                session.sessionId(), session.profileId(), session.plan(), session.sessionVersion() + 1,
                session.sessionStatus(), TurnStatus.ANSWER_ACCEPTED, session.topics(), session.currentTopicIndex(),
                session.currentQuestion(), InterviewAnswer.text(answerId, questionId, answerText),
                session.turns(), session.totalQuestionCount(), null
        );
        invariantChecker.requireValid(accepted);
        return accepted;
    }

    public InterviewSession resolveAcceptedAnswer(InterviewSession session, AnswerEvaluation evaluation,
                                                   InterviewQuestion nextQuestion) {
        require(session.sessionStatus() == SessionStatus.IN_PROGRESS
                        && session.turnStatus() == TurnStatus.ANSWER_ACCEPTED,
                "only an accepted answer can be resolved");
        validateEvaluation(session.pendingAnswer(), evaluation);
        DecisionContext context = decisionContext(session);
        FinalActionDecision decision = decisionPolicy.decide(context, evaluation);
        ActionSuggestion compatibility = ActionSuggestion.systemDerived(decision);
        validateQuestionRequirement(session, decision, nextQuestion);
        return commitResolvedTurn(session, session.pendingAnswer(), evaluation,
                compatibility, decision, nextQuestion);
    }

    /**
     * Source-compatibility overload. The model suggestion is no longer a decision input.
     */
    @Deprecated
    public InterviewSession resolveAcceptedAnswer(InterviewSession session, AnswerEvaluation evaluation,
                                                   ActionSuggestion ignoredSuggestion,
                                                   InterviewQuestion nextQuestion) {
        return resolveAcceptedAnswer(session, evaluation, nextQuestion);
    }

    public InterviewSession skip(InterviewSession session, String answerId, String questionId,
                                 InterviewQuestion nextQuestion) {
        requireAwaitingAnswer(session);
        require(session.currentQuestion().questionId().equals(questionId), "skip must reference current question");
        require(validId(answerId), "answerId is required and must not exceed 64 characters");
        require(session.turns().stream().noneMatch(turn -> turn.answer().answerId().equals(answerId)),
                "answerId already exists");
        InterviewAnswer answer = InterviewAnswer.skipped(answerId, questionId);
        AnswerEvaluation evaluation = AnswerEvaluation.skipped();
        FinalActionDecision decision = decisionPolicy.decide(decisionContext(session), evaluation);
        ActionSuggestion suggestion = ActionSuggestion.systemDerived(decision);
        validateQuestionRequirement(session, decision, nextQuestion);
        return commitResolvedTurn(session, answer, evaluation, suggestion, decision, nextQuestion);
    }

    public InterviewSession terminate(InterviewSession session) {
        require(session.sessionStatus() == SessionStatus.IN_PROGRESS
                        && session.turnStatus() == TurnStatus.AWAITING_ANSWER,
                "termination is allowed only while a question is awaiting an answer");
        InterviewSession terminated = new InterviewSession(
                session.sessionId(), session.profileId(), session.plan(), session.sessionVersion() + 1,
                SessionStatus.TERMINATED, TurnStatus.RESOLVED, session.topics(), session.currentTopicIndex(),
                session.currentQuestion(), session.pendingAnswer(), session.turns(), session.totalQuestionCount(),
                InterviewEndReason.USER_TERMINATED
        );
        invariantChecker.requireValid(terminated);
        return terminated;
    }

    public InterviewSession markFailedAfterRetryExhaustion(InterviewSession session) {
        require(!session.terminal(), "terminal session is read-only");
        InterviewSession failed = new InterviewSession(
                session.sessionId(), session.profileId(), session.plan(), session.sessionVersion() + 1,
                SessionStatus.FAILED, TurnStatus.RESOLVED, session.topics(), session.currentTopicIndex(),
                session.currentQuestion(), session.pendingAnswer(), session.turns(), session.totalQuestionCount(),
                InterviewEndReason.SYSTEM_FAILURE
        );
        invariantChecker.requireValid(failed);
        return failed;
    }

    private InterviewSession commitResolvedTurn(InterviewSession session, InterviewAnswer answer,
                                                AnswerEvaluation evaluation, ActionSuggestion suggestion,
                                                FinalActionDecision decision, InterviewQuestion nextQuestion) {
        TurnRecord turn = new TurnRecord(session.currentTopic().definition().topicId(), session.currentQuestion(),
                answer, evaluation, suggestion, decision);
        List<TurnRecord> turns = append(session.turns(), turn);
        List<TopicProgress> topics = new ArrayList<>(session.topics());
        int nextOffTopicCount = evaluation.answerStatus() == AnswerStatus.OFF_TOPIC
                ? session.currentTopic().consecutiveOffTopicCount() + 1 : 0;

        if (decision.closeCurrentTopic()) {
            List<TurnRecord> topicTurns = turns.stream()
                    .filter(item -> item.topicId().equals(session.currentTopic().definition().topicId())).toList();
            TopicOutcome outcome = topicResultProjector.project(topicTurns, false);
            topics.set(session.currentTopicIndex(), session.currentTopic().close(outcome, nextOffTopicCount));
        }

        if (decision.endInterview()) {
            InterviewEndReason endReason = decision.overrideReasonCode() == ReasonCode.INTERVIEW_QUESTION_LIMIT_REACHED
                    ? InterviewEndReason.QUESTION_LIMIT_REACHED : InterviewEndReason.PLAN_COMPLETED;
            InterviewSession completed = new InterviewSession(
                    session.sessionId(), session.profileId(), session.plan(), session.sessionVersion() + 1,
                    SessionStatus.COMPLETED, TurnStatus.RESOLVED, topics, session.currentTopicIndex(),
                    null, null, turns, session.totalQuestionCount(), endReason
            );
            invariantChecker.requireValid(completed);
            return completed;
        }

        int nextTopicIndex = session.currentTopicIndex();
        if (decision.topicDirective() == TopicDirective.SWITCH_TOPIC) {
            nextTopicIndex = findTopicIndex(topics, decision.nextTopicId());
            topics.set(nextTopicIndex, topics.get(nextTopicIndex).start());
        } else {
            topics.set(session.currentTopicIndex(), session.currentTopic().addFollowUp(
                    decision.difficultyAfter(), decision.difficultyDirective() == DifficultyDirective.LOWER,
                    nextOffTopicCount));
        }

        InterviewSession continued = new InterviewSession(
                session.sessionId(), session.profileId(), session.plan(), session.sessionVersion() + 1,
                SessionStatus.IN_PROGRESS, TurnStatus.AWAITING_ANSWER, topics, nextTopicIndex,
                nextQuestion, null, turns, session.totalQuestionCount() + 1, null
        );
        invariantChecker.requireValid(continued);
        return continued;
    }

    private void validateQuestionRequirement(InterviewSession session, FinalActionDecision decision,
                                             InterviewQuestion nextQuestion) {
        if (decision.endInterview()) {
            require(nextQuestion == null, "terminal decision must not include a next question");
        } else {
            require(nextQuestion != null, "continuing decision requires exactly one next question");
            questionPolicy.validateNextQuestion(session, decision, nextQuestion);
        }
    }

    private DecisionContext decisionContext(InterviewSession session) {
        TopicProgress next = session.topics().stream().filter(topic -> !topic.started()).findFirst().orElse(null);
        long unstarted = session.topics().stream().filter(topic -> !topic.started()).count();
        return new DecisionContext(
                session.currentTopic().difficulty(), session.currentTopic().followUpCount(),
                session.totalQuestionCount(), Math.toIntExact(unstarted), session.currentTopic().simplifyUsed(),
                session.currentTopic().consecutiveOffTopicCount(),
                next == null ? null : next.definition().topicId(),
                next == null ? null : next.definition().initialDifficulty()
        );
    }

    private void validateEvaluation(InterviewAnswer answer, AnswerEvaluation evaluation) {
        require(evaluation != null, "evaluation is required");
        require(evaluation.answerStatus() != AnswerStatus.SKIPPED, "text answer cannot receive SKIPPED evaluation");
        evaluation.evidence().forEach(evidence -> require(answer.answerText().contains(evidence.quote()),
                "evaluation evidence must be quoted from the accepted answer"));
    }

    private void validatePlan(InterviewPlanDefinition plan) {
        require(plan != null && validId(plan.planId()) && plan.planVersion() >= 1, "plan identity is invalid");
        require(plan.topics().size() == InterviewLimits.TOPIC_COUNT, "plan must contain exactly 5 topics");
        Set<String> ids = new HashSet<>();
        for (int index = 0; index < plan.topics().size(); index++) {
            PlannedTopic topic = plan.topics().get(index);
            require(validId(topic.topicId()) && ids.add(topic.topicId()), "topic ids must be valid and unique");
            require(topic.order() == index + 1, "topic order must be continuous from 1 to 5");
            require(topic.title() != null && !topic.title().isBlank() && topic.title().length() <= 120,
                    "topic title is invalid");
            require(topic.objective() != null && !topic.objective().isBlank() && topic.objective().length() <= 500,
                    "topic objective is invalid");
            require(topic.capabilityIds() != null && !topic.capabilityIds().isEmpty(),
                    "topic must reference capabilities");
            require(topic.initialDifficulty() != null, "topic initial difficulty is required");
        }
    }

    private void requireAwaitingAnswer(InterviewSession session) {
        require(session.sessionStatus() == SessionStatus.IN_PROGRESS
                        && session.turnStatus() == TurnStatus.AWAITING_ANSWER,
                "command requires one current question awaiting answer");
        require(session.currentQuestion() != null && session.pendingAnswer() == null,
                "awaiting state must contain exactly one current question and no accepted answer");
    }

    private int findTopicIndex(List<TopicProgress> topics, String topicId) {
        for (int index = 0; index < topics.size(); index++) {
            if (Objects.equals(topics.get(index).definition().topicId(), topicId)) {
                require(!topics.get(index).started(), "next topic must not have started");
                return index;
            }
        }
        throw new DomainRuleViolation("next topic does not exist: " + topicId);
    }

    private <T> List<T> replace(List<T> source, int index, T value) {
        List<T> result = new ArrayList<>(source);
        result.set(index, value);
        return List.copyOf(result);
    }

    private <T> List<T> append(List<T> source, T value) {
        List<T> result = new ArrayList<>(source);
        result.add(value);
        return List.copyOf(result);
    }

    private boolean validId(String value) {
        return value != null && !value.isBlank() && value.length() <= 64;
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new DomainRuleViolation(message);
        }
    }
}

package com.interviewagent.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class InterviewInvariantChecker {

    public List<String> validate(InterviewSession session) {
        List<String> errors = new ArrayList<>();
        if (session.sessionStatus() == SessionStatus.PREPARING) {
            validatePreparing(session, errors);
            return List.copyOf(errors);
        }
        if (session.plan() == null || session.profileId() == null) {
            errors.add("non-preparing session requires profile and plan");
            return List.copyOf(errors);
        }
        if (session.plan().topics().size() != InterviewLimits.TOPIC_COUNT
                || session.topics().size() != InterviewLimits.TOPIC_COUNT) {
            errors.add("session plan and progress must contain exactly 5 topics");
        }
        if (session.sessionVersion() < 1) {
            errors.add("sessionVersion must be positive");
        }
        int calculatedQuestions = 0;
        int openStartedTopics = 0;
        for (int index = 0; index < session.topics().size(); index++) {
            TopicProgress topic = session.topics().get(index);
            calculatedQuestions += topic.questionCount();
            if (topic.questionCount() > InterviewLimits.MAX_QUESTIONS_PER_TOPIC) {
                errors.add("topic question limit exceeded: " + topic.definition().topicId());
            }
            if (topic.followUpCount() > InterviewLimits.MAX_FOLLOW_UPS_PER_TOPIC) {
                errors.add("topic follow-up limit exceeded: " + topic.definition().topicId());
            }
            int expectedQuestions = topic.started() ? 1 + topic.followUpCount() : 0;
            if (topic.questionCount() != expectedQuestions) {
                errors.add("topic question and follow-up counters disagree: " + topic.definition().topicId());
            }
            if (!topic.started() && (topic.closed() || topic.outcome() != null)) {
                errors.add("unstarted topic cannot be closed");
            }
            if (topic.closed() != (topic.outcome() != null)) {
                errors.add("closed topic must have exactly one outcome");
            }
            if (topic.started() && !topic.closed()) {
                openStartedTopics++;
            }
            if (topic.definition().order() != index + 1) {
                errors.add("topic order must be continuous");
            }
        }
        if (calculatedQuestions != session.totalQuestionCount()) {
            errors.add("total question count does not match topic counters");
        }
        if (session.totalQuestionCount() > InterviewLimits.MAX_QUESTIONS_PER_INTERVIEW) {
            errors.add("interview question limit exceeded");
        }
        if (session.sessionStatus() == SessionStatus.IN_PROGRESS) {
            if (openStartedTopics != 1 || session.currentQuestion() == null) {
                errors.add("in-progress session must have exactly one open topic and current question");
            }
            if (session.turnStatus() == TurnStatus.ANSWER_ACCEPTED && session.pendingAnswer() == null) {
                errors.add("ANSWER_ACCEPTED requires one pending answer");
            }
            if (session.turnStatus() == TurnStatus.AWAITING_ANSWER && session.pendingAnswer() != null) {
                errors.add("AWAITING_ANSWER cannot have a pending answer");
            }
        }
        if (session.terminal() && session.turnStatus() != TurnStatus.RESOLVED) {
            errors.add("terminal session turn status must be RESOLVED");
        }

        Set<String> questionIds = new HashSet<>();
        Set<String> answerIds = new HashSet<>();
        session.turns().forEach(turn -> {
            if (!questionIds.add(turn.question().questionId())) {
                errors.add("duplicate resolved question id: " + turn.question().questionId());
            }
            if (!answerIds.add(turn.answer().answerId())) {
                errors.add("duplicate answer id: " + turn.answer().answerId());
            }
        });
        if (session.currentQuestion() != null && !questionIds.add(session.currentQuestion().questionId())) {
            errors.add("current question duplicates a resolved question");
        }
        if (session.pendingAnswer() != null && !answerIds.add(session.pendingAnswer().answerId())) {
            errors.add("pending answer duplicates a resolved answer");
        }
        int unresolvedPublishedQuestion = session.currentQuestion() == null ? 0 : 1;
        if (session.turns().size() + unresolvedPublishedQuestion != session.totalQuestionCount()) {
            errors.add("each published question must be resolved or be the single current question");
        }
        return List.copyOf(errors);
    }

    private void validatePreparing(InterviewSession session, List<String> errors) {
        if (session.sessionVersion() < 1) {
            errors.add("sessionVersion must be positive");
        }
        if (session.profileId() != null || session.plan() != null || !session.topics().isEmpty()) {
            errors.add("PREPARING session cannot expose profile, plan, or topics");
        }
        if (session.turnStatus() != TurnStatus.RESOLVED || session.currentTopicIndex() != -1
                || session.currentQuestion() != null || session.pendingAnswer() != null
                || !session.turns().isEmpty() || session.totalQuestionCount() != 0
                || session.endReason() != null) {
            errors.add("PREPARING session cannot contain interview progress");
        }
    }

    public void requireValid(InterviewSession session) {
        List<String> errors = validate(session);
        if (!errors.isEmpty()) {
            throw new DomainRuleViolation(String.join("; ", errors));
        }
    }
}

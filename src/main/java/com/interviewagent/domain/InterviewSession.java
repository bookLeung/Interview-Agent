package com.interviewagent.domain;

import java.util.List;

public record InterviewSession(
        String sessionId,
        String profileId,
        InterviewPlanDefinition plan,
        long sessionVersion,
        SessionStatus sessionStatus,
        TurnStatus turnStatus,
        List<TopicProgress> topics,
        int currentTopicIndex,
        InterviewQuestion currentQuestion,
        InterviewAnswer pendingAnswer,
        List<TurnRecord> turns,
        int totalQuestionCount,
        InterviewEndReason endReason
) {
    public InterviewSession {
        topics = List.copyOf(topics);
        turns = List.copyOf(turns);
    }

    public boolean terminal() {
        return sessionStatus == SessionStatus.COMPLETED
                || sessionStatus == SessionStatus.TERMINATED
                || sessionStatus == SessionStatus.FAILED;
    }

    public TopicProgress currentTopic() {
        if (currentTopicIndex < 0 || currentTopicIndex >= topics.size()) {
            throw new DomainRuleViolation("session has no current topic");
        }
        return topics.get(currentTopicIndex);
    }
}

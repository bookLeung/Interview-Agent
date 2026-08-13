package com.interviewagent.domain;

public record TopicProgress(
        PlannedTopic definition,
        Difficulty difficulty,
        int questionCount,
        int followUpCount,
        boolean simplifyUsed,
        int consecutiveOffTopicCount,
        boolean started,
        boolean closed,
        TopicOutcome outcome
) {
    public static TopicProgress notStarted(PlannedTopic definition) {
        return new TopicProgress(definition, definition.initialDifficulty(), 0, 0, false, 0, false, false, null);
    }

    public TopicProgress start() {
        return new TopicProgress(definition, definition.initialDifficulty(), 1, 0, false, 0, true, false, null);
    }

    public TopicProgress addFollowUp(Difficulty nextDifficulty, boolean usedSimplify, int nextOffTopicCount) {
        return new TopicProgress(definition, nextDifficulty, questionCount + 1, followUpCount + 1,
                simplifyUsed || usedSimplify, nextOffTopicCount, true, false, null);
    }

    public TopicProgress close(TopicOutcome topicOutcome, int nextOffTopicCount) {
        return new TopicProgress(definition, difficulty, questionCount, followUpCount, simplifyUsed,
                nextOffTopicCount, true, true, topicOutcome);
    }
}

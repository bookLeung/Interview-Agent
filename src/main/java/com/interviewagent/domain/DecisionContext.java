package com.interviewagent.domain;

public record DecisionContext(
        Difficulty currentDifficulty,
        int followUpCount,
        int totalQuestionCount,
        int unstartedTopicCount,
        boolean simplifyUsed,
        int consecutiveOffTopicCount,
        String nextTopicId,
        Difficulty nextTopicInitialDifficulty
) {
    public boolean lastTopic() {
        return unstartedTopicCount == 0 || nextTopicId == null;
    }
}

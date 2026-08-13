package com.interviewagent.domain;

import java.util.List;

public record PlannedTopic(
        String topicId,
        int order,
        TopicSourceType sourceType,
        String title,
        String objective,
        List<String> capabilityIds,
        Difficulty initialDifficulty
) {
    public PlannedTopic {
        capabilityIds = List.copyOf(capabilityIds);
    }
}

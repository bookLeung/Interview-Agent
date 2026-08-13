package com.interviewagent.domain;

import java.util.List;

public record InterviewPlanDefinition(String planId, int planVersion, List<PlannedTopic> topics) {
    public InterviewPlanDefinition {
        topics = List.copyOf(topics);
    }
}

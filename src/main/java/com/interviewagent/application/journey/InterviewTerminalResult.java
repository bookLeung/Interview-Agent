package com.interviewagent.application.journey;

import com.interviewagent.domain.InterviewEndReason;
import com.interviewagent.domain.TopicOutcome;

import java.util.List;

/** 只读、确定性的终态投影；生成过程绝不调用模型。 */
public record InterviewTerminalResult(
        InterviewEndReason endReason,
        int totalQuestionCount,
        List<TopicOutcome> topicOutcomes,
        InterviewReview review
) {
    public InterviewTerminalResult {
        topicOutcomes = List.copyOf(topicOutcomes);
        if (review == null) {
            throw new IllegalArgumentException("terminal result requires a review");
        }
    }
}

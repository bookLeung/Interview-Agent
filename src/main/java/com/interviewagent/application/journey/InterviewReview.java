package com.interviewagent.application.journey;

import java.util.List;

/** 候选人可阅读的确定性 I6 复盘，只从已提交的会话和审计状态推导，不含私有考察标准、模型输出或提示词。 */
public record InterviewReview(
        String endSummary,
        long durationSeconds,
        int plannedTopicCount,
        int coveredTopicCount,
        int mainQuestionCount,
        int followUpQuestionCount,
        List<InterviewReviewTopic> topics
) {
    public InterviewReview {
        if (durationSeconds < 0 || plannedTopicCount < 0 || coveredTopicCount < 0
                || mainQuestionCount < 0 || followUpQuestionCount < 0) {
            throw new IllegalArgumentException("review counters must not be negative");
        }
        topics = List.copyOf(topics);
    }
}

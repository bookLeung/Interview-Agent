package com.interviewagent.application.journey;

import com.interviewagent.domain.TopicResult;

import java.util.List;

/** 终态复盘中的一个已覆盖主题；不暴露内部评价文本。 */
public record InterviewReviewTopic(
        String topicId,
        String title,
        ReviewTopicStatus status,
        TopicResult result,
        List<String> reviewCapabilityIds,
        List<InterviewReviewQuestion> questions
) {
    public InterviewReviewTopic {
        reviewCapabilityIds = List.copyOf(reviewCapabilityIds);
        questions = List.copyOf(questions);
        if (status == ReviewTopicStatus.COMPLETED && result == null) {
            throw new IllegalArgumentException("completed review topic requires a result");
        }
        if (status != ReviewTopicStatus.COMPLETED && result != null) {
            throw new IllegalArgumentException("incomplete review topic must not invent a result");
        }
    }
}

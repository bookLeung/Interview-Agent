package com.interviewagent.application.journey;

/** 安全、可恢复的失败摘要，刻意不包含模型输出或候选人文本。 */
public record JourneyFailure(
        String stage,
        String category,
        boolean retryable,
        String workId
) {
}

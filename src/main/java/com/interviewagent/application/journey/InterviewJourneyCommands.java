package com.interviewagent.application.journey;

/** I6 纯文本输入与命令合同；此处不提供 PDF、Web、语音或外部模型选项。 */
public final class InterviewJourneyCommands {
    private InterviewJourneyCommands() {
    }

    public record Create(String sessionId, String resumeText, String jdText, String idempotencyKey) {
    }

    public record Start(String sessionId, long expectedSessionVersion, String idempotencyKey) {
    }

    public record SubmitAnswer(String sessionId, long expectedSessionVersion, String questionId,
                               String answerId, String answerText, String idempotencyKey) {
    }

    public record SkipQuestion(String sessionId, long expectedSessionVersion, String questionId,
                               String answerId, String idempotencyKey) {
    }

    public record RetryPreparation(String sessionId, long expectedSessionVersion, String workId,
                                   String idempotencyKey) {
    }

    public record RetryTurn(String sessionId, long expectedSessionVersion, String workId,
                            String idempotencyKey) {
    }

    public record Terminate(String sessionId, long expectedSessionVersion, String idempotencyKey) {
    }
}

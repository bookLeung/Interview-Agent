package com.interviewagent.application.preparation;

public final class PreparationCommands {
    private PreparationCommands() {
    }

    public record CreateInterview(String sessionId, String resumeText, String jdText, String idempotencyKey) {
    }

    public record RetryPreparation(String sessionId, long expectedSessionVersion,
                                   String workId, String idempotencyKey) {
    }
}

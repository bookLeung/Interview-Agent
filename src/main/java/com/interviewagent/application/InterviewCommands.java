package com.interviewagent.application;

import com.interviewagent.domain.InterviewPlanDefinition;

public final class InterviewCommands {
    private InterviewCommands() {
    }

    public record CreateReady(String sessionId, String profileId, InterviewPlanDefinition plan,
                              String idempotencyKey) {
    }

    /** Starts only from the first question bundle already frozen during preparation. */
    public record Start(String sessionId, long expectedSessionVersion, String idempotencyKey) {
    }

    public record SubmitAnswer(String sessionId, long expectedSessionVersion, String questionId,
                               String answerId, String answerText, String idempotencyKey) {
    }

    public record SkipQuestion(String sessionId, long expectedSessionVersion, String questionId,
                               String answerId, String idempotencyKey) {
    }

    public record RetryTurn(String sessionId, long expectedSessionVersion, String workId,
                            String idempotencyKey) {
    }

    public record Terminate(String sessionId, long expectedSessionVersion, String idempotencyKey) {
    }
}

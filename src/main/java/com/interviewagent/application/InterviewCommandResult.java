package com.interviewagent.application;

import com.interviewagent.domain.InterviewSession;

public record InterviewCommandResult(
        InterviewSession session,
        boolean idempotentReplay,
        String workId,
        boolean completed
) {
    public static InterviewCommandResult completed(InterviewSession session, String workId) {
        return new InterviewCommandResult(session, false, workId, true);
    }

    public static InterviewCommandResult inProgress(InterviewSession session, String workId) {
        return new InterviewCommandResult(session, false, workId, false);
    }

    public InterviewCommandResult asReplay() {
        return new InterviewCommandResult(session, true, workId, completed);
    }
}

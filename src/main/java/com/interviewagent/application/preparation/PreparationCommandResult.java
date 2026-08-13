package com.interviewagent.application.preparation;

import com.interviewagent.domain.InterviewSession;

public record PreparationCommandResult(
        InterviewSession session,
        String workId,
        boolean completed,
        boolean idempotentReplay
) {
    public PreparationCommandResult asReplay() {
        return new PreparationCommandResult(session, workId, completed, true);
    }
}

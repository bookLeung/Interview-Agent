package com.interviewagent.application;

import com.interviewagent.domain.InterviewSession;

public final class SessionVersionConflictException extends RuntimeException {
    private final InterviewSession currentSession;

    public SessionVersionConflictException(long expected, InterviewSession currentSession) {
        super("expected sessionVersion " + expected + " but current version is " + currentSession.sessionVersion());
        this.currentSession = currentSession;
    }

    public InterviewSession currentSession() {
        return currentSession;
    }
}

package com.interviewagent.application;

public final class InjectedTurnCrashException extends RuntimeException {
    public InjectedTurnCrashException(TurnFailurePoint point) {
        super("injected crash at " + point);
    }
}

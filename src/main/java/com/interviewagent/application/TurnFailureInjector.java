package com.interviewagent.application;

@FunctionalInterface
public interface TurnFailureInjector {
    TurnFailureInjector NONE = point -> { };

    void check(TurnFailurePoint point);
}

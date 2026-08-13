package com.interviewagent.application;

import java.time.Duration;

@FunctionalInterface
public interface RetrySleeper {
    RetrySleeper THREAD_SLEEPER = duration -> {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new TurnProcessingException("MODEL_TIMEOUT", "automatic retry wait was interrupted", exception);
        }
    };

    void sleep(Duration duration);
}

package com.interviewagent.application;

/** Retryable signal: another owner still holds a valid question-generation lease. */
public final class QuestionGenerationBusyException extends RuntimeException {
    public QuestionGenerationBusyException(String message) {
        super(message);
    }
}

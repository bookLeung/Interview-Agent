package com.interviewagent.application;

/** Fencing rejection for an owner whose generation epoch has already been superseded. */
public final class StaleQuestionGenerationLeaseException extends RuntimeException {
    public StaleQuestionGenerationLeaseException(String message) {
        super(message);
    }
}

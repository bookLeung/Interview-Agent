package com.interviewagent.application;

public final class TurnProcessingException extends RuntimeException {
    private final String errorCategory;

    public TurnProcessingException(String errorCategory, String message, Throwable cause) {
        super(message, cause);
        this.errorCategory = errorCategory;
    }

    public String errorCategory() {
        return errorCategory;
    }
}

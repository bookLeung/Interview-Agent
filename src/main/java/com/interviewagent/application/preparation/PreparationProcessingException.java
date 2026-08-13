package com.interviewagent.application.preparation;

public final class PreparationProcessingException extends RuntimeException {
    private final String errorCategory;

    public PreparationProcessingException(String errorCategory, String safeMessage, Throwable cause) {
        super(safeMessage, cause);
        this.errorCategory = errorCategory;
    }

    public String errorCategory() {
        return errorCategory;
    }
}

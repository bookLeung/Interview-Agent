package com.interviewagent.model.gateway;

/** Token usage reported by the supplier; null values mean the supplier omitted usage. */
public record ModelTokenUsage(
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens
) {
    public static final ModelTokenUsage UNKNOWN = new ModelTokenUsage(null, null, null);

    public ModelTokenUsage {
        requireNonNegative(promptTokens, "promptTokens");
        requireNonNegative(completionTokens, "completionTokens");
        requireNonNegative(totalTokens, "totalTokens");
    }

    private static void requireNonNegative(Integer value, String field) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
    }
}

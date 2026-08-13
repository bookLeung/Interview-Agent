package com.interviewagent.model.gateway;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Auditable metadata for one supplier attempt. It intentionally contains no key, prompt, answer,
 * resume, raw response, authorization header, or reasoning content.
 */
public record ModelInvocationMetadata(
        String provider,
        String region,
        String baseUrlConfigVersion,
        String requestedModel,
        String actualModel,
        String modelConfigVersion,
        String promptVersion,
        String contractVersion,
        String responseId,
        String finishReason,
        ModelTokenUsage tokenUsage,
        Instant startedAt,
        Instant completedAt,
        int attemptIndex,
        Integer httpStatus,
        String providerErrorCode,
        String promptSha256,
        String responseFormat,
        Boolean thinkingDisabled,
        Double temperature,
        Long requestTimeoutMs
) {
    public ModelInvocationMetadata {
        provider = requireText(provider, "provider");
        region = requireText(region, "region");
        baseUrlConfigVersion = requireText(baseUrlConfigVersion, "baseUrlConfigVersion");
        requestedModel = requireText(requestedModel, "requestedModel");
        modelConfigVersion = requireText(modelConfigVersion, "modelConfigVersion");
        promptVersion = requireText(promptVersion, "promptVersion");
        contractVersion = requireText(contractVersion, "contractVersion");
        tokenUsage = Objects.requireNonNull(tokenUsage, "tokenUsage");
        startedAt = Objects.requireNonNull(startedAt, "startedAt");
        completedAt = Objects.requireNonNull(completedAt, "completedAt");
        if (completedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("completedAt must not be before startedAt");
        }
        if (attemptIndex < 0) {
            throw new IllegalArgumentException("attemptIndex must not be negative");
        }
        if (httpStatus != null && (httpStatus < 100 || httpStatus > 599)) {
            throw new IllegalArgumentException("httpStatus must be between 100 and 599");
        }
        if (promptSha256 != null && !promptSha256.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("promptSha256 must be a lowercase SHA-256 hex digest");
        }
        if (responseFormat != null && !responseFormat.matches("[A-Z0-9_]{1,40}")) {
            throw new IllegalArgumentException("responseFormat must be a safe enum-like value");
        }
        if (temperature != null && (!Double.isFinite(temperature) || temperature < 0 || temperature > 2)) {
            throw new IllegalArgumentException("temperature must be finite and between 0 and 2");
        }
        if (requestTimeoutMs != null && requestTimeoutMs <= 0) {
            throw new IllegalArgumentException("requestTimeoutMs must be positive");
        }
    }

    /** Compatibility constructor for metadata created before request fingerprints were recorded. */
    public ModelInvocationMetadata(
            String provider, String region, String baseUrlConfigVersion, String requestedModel,
            String actualModel, String modelConfigVersion, String promptVersion, String contractVersion,
            String responseId, String finishReason, ModelTokenUsage tokenUsage, Instant startedAt,
            Instant completedAt, int attemptIndex, Integer httpStatus, String providerErrorCode) {
        this(provider, region, baseUrlConfigVersion, requestedModel, actualModel, modelConfigVersion,
                promptVersion, contractVersion, responseId, finishReason, tokenUsage, startedAt, completedAt,
                attemptIndex, httpStatus, providerErrorCode, null, null, null, null, null);
    }

    public long durationMs() {
        return Duration.between(startedAt, completedAt).toMillis();
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}

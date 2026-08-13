package com.interviewagent.model.gateway;

import java.util.Objects;
import java.util.Optional;

/** A classified model failure. The message must be safe for logs and must not contain raw payloads. */
public final class ModelGatewayException extends RuntimeException {
    private final ModelErrorCategory category;
    private final ModelInvocationMetadata metadata;

    public ModelGatewayException(ModelErrorCategory category, String safeMessage) {
        this(category, safeMessage, null, null);
    }

    public ModelGatewayException(ModelErrorCategory category, String safeMessage, Throwable cause) {
        this(category, safeMessage, cause, null);
    }

    public ModelGatewayException(
            ModelErrorCategory category,
            String safeMessage,
            Throwable cause,
            ModelInvocationMetadata metadata
    ) {
        super(requireSafeMessage(safeMessage), cause);
        this.category = Objects.requireNonNull(category, "category");
        this.metadata = metadata;
    }

    public ModelErrorCategory category() {
        return category;
    }

    public boolean automaticallyRetryable() {
        return category.automaticallyRetryable();
    }

    public Optional<ModelInvocationMetadata> metadata() {
        return Optional.ofNullable(metadata);
    }

    private static String requireSafeMessage(String value) {
        Objects.requireNonNull(value, "safeMessage");
        if (value.isBlank()) {
            throw new IllegalArgumentException("safeMessage must not be blank");
        }
        return value;
    }
}

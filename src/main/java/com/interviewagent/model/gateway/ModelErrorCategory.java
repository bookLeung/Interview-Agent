package com.interviewagent.model.gateway;

/** Stable project error categories independent of supplier error codes. */
public enum ModelErrorCategory {
    MODEL_NETWORK_ERROR(true),
    MODEL_TIMEOUT(true),
    MODEL_RATE_LIMITED(true),
    MODEL_ACCOUNT_ERROR(false),
    MODEL_PROVIDER_UNAVAILABLE(true),
    MODEL_REQUEST_INVALID(false),
    MODEL_AUTH_OR_CONFIG_ERROR(false),
    MODEL_OUTPUT_TRUNCATED(true),
    INVALID_MODEL_OUTPUT(true);

    private final boolean automaticallyRetryable;

    ModelErrorCategory(boolean automaticallyRetryable) {
        this.automaticallyRetryable = automaticallyRetryable;
    }

    public boolean automaticallyRetryable() {
        return automaticallyRetryable;
    }
}

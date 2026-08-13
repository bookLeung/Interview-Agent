package com.interviewagent.model.gateway;

import java.time.Duration;
import java.util.Objects;

/**
 * Decides whether the one persisted per-work automatic retry allowance may be consumed.
 * This policy never loops, sleeps, or resets the allowance for a new gateway invocation.
 */
public final class AutomaticRetryPolicy {
    private final Duration minimumAttemptBudget;

    public AutomaticRetryPolicy(Duration minimumAttemptBudget) {
        this.minimumAttemptBudget = Objects.requireNonNull(minimumAttemptBudget, "minimumAttemptBudget");
        if (minimumAttemptBudget.isZero() || minimumAttemptBudget.isNegative()) {
            throw new IllegalArgumentException("minimumAttemptBudget must be positive");
        }
    }

    public RetryDecision decide(
            ModelErrorCategory category,
            boolean automaticRetryAlreadyUsed,
            Duration proposedBackoff,
            OperationDeadline deadline
    ) {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(proposedBackoff, "proposedBackoff");
        Objects.requireNonNull(deadline, "deadline");
        if (proposedBackoff.isNegative()) {
            throw new IllegalArgumentException("proposedBackoff must not be negative");
        }
        if (!category.automaticallyRetryable()) {
            return RetryDecision.reject(RetryDecision.Reason.NON_RETRYABLE_CATEGORY);
        }
        if (automaticRetryAlreadyUsed) {
            return RetryDecision.reject(RetryDecision.Reason.AUTOMATIC_RETRY_ALREADY_USED);
        }
        if (deadline.expired()) {
            return RetryDecision.reject(RetryDecision.Reason.DEADLINE_EXPIRED);
        }
        Duration required = proposedBackoff.plus(minimumAttemptBudget);
        if (!deadline.canFit(required)) {
            return RetryDecision.reject(RetryDecision.Reason.INSUFFICIENT_TIME);
        }
        return RetryDecision.allow(proposedBackoff);
    }

    public Duration minimumAttemptBudget() {
        return minimumAttemptBudget;
    }
}

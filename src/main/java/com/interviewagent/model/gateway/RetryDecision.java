package com.interviewagent.model.gateway;

import java.time.Duration;
import java.util.Objects;

/** Pure retry decision; it neither sleeps nor consumes the persisted allowance. */
public record RetryDecision(
        boolean shouldRetry,
        Duration delay,
        Reason reason
) {
    public enum Reason {
        RETRY_ALLOWED,
        NON_RETRYABLE_CATEGORY,
        AUTOMATIC_RETRY_ALREADY_USED,
        DEADLINE_EXPIRED,
        INSUFFICIENT_TIME
    }

    public RetryDecision {
        delay = Objects.requireNonNull(delay, "delay");
        reason = Objects.requireNonNull(reason, "reason");
        if (delay.isNegative()) {
            throw new IllegalArgumentException("delay must not be negative");
        }
        if (shouldRetry != (reason == Reason.RETRY_ALLOWED)) {
            throw new IllegalArgumentException("shouldRetry must agree with reason");
        }
        if (!shouldRetry && !delay.isZero()) {
            throw new IllegalArgumentException("rejected retry must have zero delay");
        }
    }

    static RetryDecision allow(Duration delay) {
        return new RetryDecision(true, delay, Reason.RETRY_ALLOWED);
    }

    static RetryDecision reject(Reason reason) {
        return new RetryDecision(false, Duration.ZERO, reason);
    }
}

package com.interviewagent.model.gateway;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/** An absolute operation deadline shared by every model and local step in one operation. */
public final class OperationDeadline {
    private final Clock clock;
    private final Instant expiresAt;

    private OperationDeadline(Clock clock, Instant expiresAt) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.expiresAt = Objects.requireNonNull(expiresAt, "expiresAt");
    }

    public static OperationDeadline at(Clock clock, Instant expiresAt) {
        return new OperationDeadline(clock, expiresAt);
    }

    public static OperationDeadline after(Clock clock, Duration budget) {
        Objects.requireNonNull(budget, "budget");
        if (budget.isZero() || budget.isNegative()) {
            throw new IllegalArgumentException("budget must be positive");
        }
        return new OperationDeadline(clock, clock.instant().plus(budget));
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public Duration remaining() {
        Duration value = Duration.between(clock.instant(), expiresAt);
        return value.isNegative() ? Duration.ZERO : value;
    }

    public boolean expired() {
        return !clock.instant().isBefore(expiresAt);
    }

    public boolean canFit(Duration required) {
        Objects.requireNonNull(required, "required");
        if (required.isNegative()) {
            throw new IllegalArgumentException("required must not be negative");
        }
        return !expired() && remaining().compareTo(required) >= 0;
    }

    /** Returns a per-attempt timeout that preserves {@code reserve} for later work. */
    public Duration boundedAttemptTimeout(Duration preferred, Duration reserve) {
        requireNonNegative(preferred, "preferred");
        requireNonNegative(reserve, "reserve");
        Duration available = remaining().minus(reserve);
        if (available.isNegative() || available.isZero()) {
            return Duration.ZERO;
        }
        return available.compareTo(preferred) < 0 ? available : preferred;
    }

    private static void requireNonNegative(Duration value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isNegative()) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
    }
}

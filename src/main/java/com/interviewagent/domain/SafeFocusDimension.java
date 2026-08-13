package com.interviewagent.domain;

/**
 * Backend-approved, answer-neutral ways to focus a follow-up question.
 * The model selects only this enum; it cannot author a free-text hint.
 */
public enum SafeFocusDimension {
    DEFINITION,
    MECHANISM,
    TRIGGER_CONDITION,
    TRADE_OFF,
    FAILURE_MODE,
    RECOVERY,
    CONCURRENCY_CONFLICT,
    OBSERVABILITY,
    EVIDENCE,
    BOUNDARY
}

package com.interviewagent.persistence;

import com.interviewagent.application.InterviewCommandType;

import java.time.Instant;

public record IdempotencyRecord(
        String sessionId,
        InterviewCommandType commandType,
        String idempotencyKey,
        String requestFingerprint,
        IdempotencyStatus status,
        String workId,
        String responseJson,
        Instant createdAt,
        Instant updatedAt
) {
}

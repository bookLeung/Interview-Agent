package com.interviewagent.application;

import com.interviewagent.model.gateway.OperationDeadline;

public record TurnProcessingContext(
        String sessionId,
        String workId,
        OperationDeadline deadline,
        int attemptIndex
) {
}

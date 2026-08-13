package com.interviewagent.audit;

import com.interviewagent.model.contract.v1.ContractRef;

import java.time.Instant;
import java.util.List;

public record AuditEventContract(
        String eventId,
        String sessionId,
        long sequence,
        AuditEventType eventType,
        Instant occurredAt,
        String correlationId,
        String causationId,
        String operationId,
        String idempotencyKeyRef,
        AuditProducer producerRole,
        String componentVersion,
        String contractVersion,
        String modelProvider,
        String modelName,
        String modelConfigVersion,
        String promptVersion,
        String fixtureId,
        List<ContractRef> inputRefs,
        List<ContractRef> outputRefs,
        long sessionVersionBefore,
        long sessionVersionAfter,
        AuditEventStatus status,
        long durationMs,
        int retryIndex,
        String errorCategory,
        ReasonCode reasonCode,
        String shortBasis
) {
}

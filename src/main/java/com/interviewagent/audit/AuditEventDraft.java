package com.interviewagent.audit;

import com.interviewagent.model.contract.v1.ContractRef;

import java.util.List;

public record AuditEventDraft(
        AuditEventType eventType,
        AuditProducer producer,
        AuditEventStatus status,
        ReasonCode reasonCode,
        long sessionVersionBefore,
        long sessionVersionAfter,
        String operationId,
        String idempotencyKeyRef,
        List<ContractRef> inputRefs,
        List<ContractRef> outputRefs,
        int retryIndex,
        String errorCategory,
        long durationMs,
        String shortBasis,
        String fixtureId
) {
    public AuditEventDraft {
        inputRefs = List.copyOf(inputRefs);
        outputRefs = List.copyOf(outputRefs);
    }
}

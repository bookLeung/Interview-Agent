package com.interviewagent.audit;

import com.interviewagent.application.IdentifierGenerator;

import java.time.Clock;

public final class AuditEventFactory {
    private static final String COMPONENT_VERSION = "0.2.0";
    private static final String CONTRACT_VERSION = "1.0";
    private final Clock clock;
    private final IdentifierGenerator identifiers;

    public AuditEventFactory(Clock clock, IdentifierGenerator identifiers) {
        this.clock = clock;
        this.identifiers = identifiers;
    }

    public AuditEventContract create(String sessionId, long sequence, String correlationId,
                                     String causationId, AuditEventDraft draft) {
        return new AuditEventContract(
                identifiers.nextId("event"),
                sessionId,
                sequence,
                draft.eventType(),
                clock.instant(),
                correlationId,
                causationId,
                draft.operationId(),
                draft.idempotencyKeyRef(),
                draft.producer(),
                COMPONENT_VERSION,
                CONTRACT_VERSION,
                null,
                null,
                null,
                null,
                draft.fixtureId(),
                draft.inputRefs(),
                draft.outputRefs(),
                draft.sessionVersionBefore(),
                draft.sessionVersionAfter(),
                draft.status(),
                draft.durationMs(),
                draft.retryIndex(),
                draft.errorCategory(),
                draft.reasonCode(),
                draft.shortBasis()
        );
    }
}

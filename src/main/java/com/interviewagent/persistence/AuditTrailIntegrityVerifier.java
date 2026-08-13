package com.interviewagent.persistence;

import com.interviewagent.audit.AuditEventContract;
import com.interviewagent.audit.AuditEventType;
import com.interviewagent.domain.InterviewInvariantChecker;
import com.interviewagent.domain.SessionStatus;

import java.util.List;

public final class AuditTrailIntegrityVerifier {
    private final JdbcInterviewStore store;
    private final PersistenceJsonCodec codec;
    private final InterviewInvariantChecker invariants;

    public AuditTrailIntegrityVerifier(JdbcInterviewStore store, PersistenceJsonCodec codec,
                                       InterviewInvariantChecker invariants) {
        this.store = store;
        this.codec = codec;
        this.invariants = invariants;
    }

    public void verify(StoredSession stored) {
        String sessionId = stored.session().sessionId();
        String rawSnapshot = store.readSnapshotJson(sessionId);
        if (!codec.hash(rawSnapshot).equals(stored.snapshotHash())) {
            throw new StateIntegrityException("snapshot hash mismatch for " + sessionId);
        }
        invariants.requireValid(stored.session());
        List<AuditEventContract> events = store.listAuditEvents(sessionId);
        if (events.size() != stored.lastEventSequence()) {
            throw new StateIntegrityException("audit event count does not match last sequence for " + sessionId);
        }
        long expectedSequence = 1;
        long projectedVersion = 0;
        for (AuditEventContract event : events) {
            if (event.sequence() != expectedSequence++) {
                throw new StateIntegrityException("audit sequence gap for " + sessionId);
            }
            if (!event.sessionId().equals(sessionId)) {
                throw new StateIntegrityException("audit event references another session");
            }
            if (event.sessionVersionBefore() != projectedVersion) {
                throw new StateIntegrityException("audit version chain breaks at sequence " + event.sequence());
            }
            if (event.sessionVersionAfter() < event.sessionVersionBefore()
                    || event.sessionVersionAfter() > event.sessionVersionBefore() + 1) {
                throw new StateIntegrityException("audit version transition is invalid at sequence " + event.sequence());
            }
            projectedVersion = event.sessionVersionAfter();
        }
        if (projectedVersion != stored.session().sessionVersion()) {
            throw new StateIntegrityException("audit projection version differs from snapshot");
        }
        verifyTerminalProjection(stored.session().sessionStatus(), events);
    }

    private void verifyTerminalProjection(SessionStatus status, List<AuditEventContract> events) {
        AuditEventType expected = switch (status) {
            case COMPLETED -> AuditEventType.INTERVIEW_COMPLETED;
            case TERMINATED -> AuditEventType.INTERVIEW_TERMINATED;
            case FAILED -> AuditEventType.INTERVIEW_FAILED;
            default -> null;
        };
        if (expected != null && events.stream().noneMatch(event -> event.eventType() == expected)) {
            throw new StateIntegrityException("terminal snapshot lacks " + expected + " event");
        }
    }
}

package com.interviewagent.persistence;

import com.interviewagent.domain.InterviewSession;
import com.interviewagent.domain.SessionStatus;
import com.interviewagent.domain.TurnStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcInterviewStoreOwnershipTest {
    private JdbcInterviewStore store;
    private JdbcTemplate jdbc;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:ownership-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        store = new JdbcInterviewStore(source, new PersistenceJsonCodec());
        store.initializeSchema();
        jdbc = new JdbcTemplate(source);
    }

    @Test
    void databaseAllowsOnlyOneActiveSessionPerCandidate() {
        Instant now = Instant.parse("2026-08-13T00:00:00Z");
        store.insertSessionForCandidate("candidate-a", session("active-1", SessionStatus.READY), null, 0, now);

        assertThat(store.findActiveSessionId("candidate-a")).contains("active-1");
        assertThat(store.claimCandidateSession("candidate-a", "active-1", now)).isTrue();
        assertThatThrownBy(() -> store.insertSessionForCandidate(
                "candidate-a", session("active-2", SessionStatus.PREPARING), null, 0, now))
                .isInstanceOf(IllegalStateException.class);

        store.insertSessionForCandidate("candidate-b", session("other-active", SessionStatus.IN_PROGRESS),
                null, 0, now);
        assertThat(store.findActiveSessionId("candidate-b")).contains("other-active");
    }

    @Test
    void claimIsIdempotentAndReservesTheSlotBeforeSnapshotCreation() {
        Instant now = Instant.parse("2026-08-13T00:00:00Z");

        assertThat(store.claimCandidateSession("candidate-a", "reserved", now)).isTrue();
        assertThat(store.claimCandidateSession("candidate-a", "reserved", now)).isTrue();
        assertThat(store.claimCandidateSession("candidate-a", "loser", now)).isFalse();
        assertThat(store.findActiveSessionId("candidate-a")).contains("reserved");
        assertThat(store.candidateOwnsSession("candidate-a", "reserved")).isTrue();
    }

    @Test
    void terminalSessionRetainsOwnershipButIsNotActive() {
        store.insertSessionForCandidate("candidate-a", session("completed", SessionStatus.COMPLETED),
                null, 0, Instant.parse("2026-08-01T00:00:00Z"));

        assertThat(store.findActiveSessionId("candidate-a")).isEmpty();
        assertThat(store.candidateOwnsSession("candidate-a", "completed")).isTrue();
        assertThat(store.candidateOwnsSession("candidate-b", "completed")).isFalse();
    }

    @Test
    void deleteChecksOwnershipAndRemovesEveryAggregateChild() {
        Instant now = Instant.parse("2026-08-13T00:00:00Z");
        store.insertSessionForCandidate("candidate-a", session("delete-me", SessionStatus.COMPLETED), null, 0, now);
        store.recordIntegrityIncident("delete-me", "test", now);
        jdbc.update("""
                INSERT INTO audit_event(event_id, session_id, sequence_no, event_type,
                    session_version_before, session_version_after, event_json, occurred_at)
                VALUES ('event-1', 'delete-me', 1, 'TEST', 0, 0, '{}', ?)
                """, now.toString());

        assertThat(store.deleteInterview("candidate-b", "delete-me")).isFalse();
        assertThat(store.deleteInterview("candidate-a", "delete-me")).isTrue();
        assertThat(store.findSession("delete-me")).isEmpty();
        assertThat(store.countRows("audit_event")).isZero();
        assertThat(store.countRows("state_integrity_incident")).isZero();
    }

    @Test
    void expiryDeletesOnlyTerminalSessionsOlderThanCutoff() {
        Instant cutoff = Instant.parse("2026-07-14T00:00:00Z");
        store.insertSessionForCandidate("old", session("old-terminal", SessionStatus.TERMINATED),
                null, 0, cutoff.minusSeconds(1));
        store.insertSessionForCandidate("new", session("new-terminal", SessionStatus.FAILED),
                null, 0, cutoff);
        store.insertSessionForCandidate("active", session("old-active", SessionStatus.READY),
                null, 0, cutoff.minusSeconds(1));

        assertThat(store.deleteExpiredInterviews(cutoff)).isOne();
        assertThat(store.findSession("old-terminal")).isEmpty();
        assertThat(store.findSession("new-terminal")).isPresent();
        assertThat(store.findSession("old-active")).isPresent();
    }

    private InterviewSession session(String id, SessionStatus status) {
        return new InterviewSession(id, null, null, 0, status, TurnStatus.AWAITING_ANSWER,
                List.of(), -1, null, null, List.of(), 0, null);
    }
}

package com.interviewagent.persistence;

import com.interviewagent.application.InterviewCommandResult;
import com.interviewagent.application.InterviewCommandType;
import com.interviewagent.audit.AuditEventContract;
import com.interviewagent.domain.InterviewSession;
import com.interviewagent.domain.QuestionBundle;
import com.interviewagent.domain.ProducerRole;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.gateway.ModelInvocationMetadata;
import com.interviewagent.model.gateway.ModelInvocationRecord;
import com.interviewagent.model.gateway.ModelTokenUsage;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

public final class JdbcInterviewStore {
    public static final String FIXED_CANDIDATE_ID = "local-candidate";
    public static final Duration DEFAULT_TERMINAL_RETENTION = Duration.ofDays(30);
    public static final String FROZEN_PLAN_POLICY_V1 = "FROZEN_PLAN_V1";
    public static final String LEGACY_UNPLANNED_POLICY_V0 = "LEGACY_UNPLANNED_V0";
    private final JdbcTemplate jdbc;
    private final PersistenceJsonCodec codec;
    private final TransactionTemplate transactions;

    public JdbcInterviewStore(DataSource dataSource, PersistenceJsonCodec codec) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.codec = codec;
        this.transactions = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    public void initializeSchema() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS interview_snapshot (
                    session_id VARCHAR(64) PRIMARY KEY,
                    candidate_id VARCHAR(64) NOT NULL DEFAULT 'local-candidate',
                    session_version BIGINT NOT NULL,
                    session_status VARCHAR(32) NOT NULL,
                    snapshot_json CLOB NOT NULL,
                    snapshot_hash CHAR(64) NOT NULL,
                    active_work_id VARCHAR(64),
                    plan_required BOOLEAN NOT NULL DEFAULT FALSE,
                    assessment_policy_version VARCHAR(40) NOT NULL DEFAULT 'LEGACY_UNPLANNED_V0',
                    last_event_sequence BIGINT NOT NULL,
                    updated_at VARCHAR(40) NOT NULL
                )
                """);
        jdbc.execute("ALTER TABLE interview_snapshot ADD COLUMN IF NOT EXISTS candidate_id VARCHAR(64) NOT NULL DEFAULT 'local-candidate'");
        jdbc.execute("""
                ALTER TABLE interview_snapshot ADD COLUMN IF NOT EXISTS active_candidate_id VARCHAR(64)
                    GENERATED ALWAYS AS (
                        CASE WHEN session_status IN ('COMPLETED', 'TERMINATED', 'FAILED')
                             THEN NULL ELSE candidate_id END
                    )
                """);
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_candidate_active_session ON interview_snapshot(active_candidate_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_snapshot_candidate ON interview_snapshot(candidate_id)");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS candidate_session (
                    session_id VARCHAR(64) PRIMARY KEY,
                    candidate_id VARCHAR(64) NOT NULL,
                    claimed_at VARCHAR(40) NOT NULL,
                    terminal_at VARCHAR(40),
                    active_candidate_id VARCHAR(64) GENERATED ALWAYS AS (
                        CASE WHEN terminal_at IS NULL THEN candidate_id ELSE NULL END
                    )
                )
                """);
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_candidate_session_active ON candidate_session(active_candidate_id)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_candidate_session_candidate ON candidate_session(candidate_id)");
        jdbc.update("""
                INSERT INTO candidate_session(session_id, candidate_id, claimed_at, terminal_at)
                SELECT s.session_id, s.candidate_id, s.updated_at,
                       CASE WHEN s.session_status IN ('COMPLETED', 'TERMINATED', 'FAILED')
                            THEN s.updated_at ELSE NULL END
                FROM interview_snapshot s
                WHERE NOT EXISTS (SELECT 1 FROM candidate_session c WHERE c.session_id=s.session_id)
                """);
        jdbc.execute("ALTER TABLE interview_snapshot ADD COLUMN IF NOT EXISTS plan_required BOOLEAN NOT NULL DEFAULT FALSE");
        jdbc.execute("ALTER TABLE interview_snapshot ADD COLUMN IF NOT EXISTS assessment_policy_version VARCHAR(40) NOT NULL DEFAULT 'LEGACY_UNPLANNED_V0'");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS audit_event (
                    event_id VARCHAR(64) PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL,
                    sequence_no BIGINT NOT NULL,
                    event_type VARCHAR(64) NOT NULL,
                    session_version_before BIGINT NOT NULL,
                    session_version_after BIGINT NOT NULL,
                    event_json CLOB NOT NULL,
                    occurred_at VARCHAR(40) NOT NULL,
                    CONSTRAINT uq_audit_sequence UNIQUE(session_id, sequence_no),
                    CONSTRAINT fk_audit_session FOREIGN KEY(session_id) REFERENCES interview_snapshot(session_id)
                )
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS turn_work (
                    work_id VARCHAR(64) PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL,
                    question_id VARCHAR(64) NOT NULL,
                    base_session_version BIGINT NOT NULL,
                    command_type VARCHAR(32) NOT NULL,
                    work_status VARCHAR(32) NOT NULL,
                    answer_json CLOB NOT NULL,
                    evaluation_json CLOB,
                    suggestion_json CLOB,
                    decision_json CLOB,
                    generated_question_json CLOB,
                    generated_bundle_id VARCHAR(64),
                    generated_assessment_plan_id VARCHAR(64),
                    generation_owner VARCHAR(128),
                    generation_lease_until VARCHAR(40),
                    generation_epoch BIGINT NOT NULL DEFAULT 0,
                    evaluation_contract_json CLOB,
                    suggestion_contract_json CLOB,
                    generated_question_contract_json CLOB,
                    automatic_retry_count INT NOT NULL DEFAULT 0,
                    developer_retry_count INT NOT NULL,
                    processing_failure_count INT NOT NULL,
                    last_error_category VARCHAR(80),
                    created_at VARCHAR(40) NOT NULL,
                    updated_at VARCHAR(40) NOT NULL,
                    CONSTRAINT uq_session_question_work UNIQUE(session_id, question_id),
                    CONSTRAINT fk_work_session FOREIGN KEY(session_id) REFERENCES interview_snapshot(session_id)
                )
                """);
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS automatic_retry_count INT NOT NULL DEFAULT 0");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS evaluation_contract_json CLOB");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS suggestion_contract_json CLOB");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS generated_question_contract_json CLOB");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS generated_bundle_id VARCHAR(64)");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS generated_assessment_plan_id VARCHAR(64)");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS generation_owner VARCHAR(128)");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS generation_lease_until VARCHAR(40)");
        jdbc.execute("ALTER TABLE turn_work ADD COLUMN IF NOT EXISTS generation_epoch BIGINT NOT NULL DEFAULT 0");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS idempotency_record (
                    session_id VARCHAR(64) NOT NULL,
                    command_type VARCHAR(32) NOT NULL,
                    idempotency_key VARCHAR(64) NOT NULL,
                    request_fingerprint CHAR(64) NOT NULL,
                    record_status VARCHAR(20) NOT NULL,
                    work_id VARCHAR(64),
                    response_json CLOB,
                    created_at VARCHAR(40) NOT NULL,
                    updated_at VARCHAR(40) NOT NULL,
                    PRIMARY KEY(session_id, command_type, idempotency_key),
                    CONSTRAINT fk_idempotency_session FOREIGN KEY(session_id) REFERENCES interview_snapshot(session_id)
                )
                """);
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_work_session_status ON turn_work(session_id, work_status)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_idempotency_work ON idempotency_record(work_id)");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS preparation_context (
                    session_id VARCHAR(64) PRIMARY KEY,
                    sanitized_resume_text CLOB NOT NULL,
                    sanitized_jd_text CLOB,
                    language_hint VARCHAR(16) NOT NULL,
                    capability_catalog_version VARCHAR(16) NOT NULL,
                    resume_profile_json CLOB,
                    interview_plan_json CLOB,
                    resume_contract_json CLOB,
                    plan_contract_json CLOB,
                    created_at VARCHAR(40) NOT NULL,
                    updated_at VARCHAR(40) NOT NULL,
                    CONSTRAINT fk_preparation_context_session FOREIGN KEY(session_id)
                        REFERENCES interview_snapshot(session_id)
                )
                """);
        jdbc.execute("ALTER TABLE preparation_context ADD COLUMN IF NOT EXISTS resume_contract_json CLOB");
        jdbc.execute("ALTER TABLE preparation_context ADD COLUMN IF NOT EXISTS plan_contract_json CLOB");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS preparation_work (
                    work_id VARCHAR(64) PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL,
                    work_status VARCHAR(32) NOT NULL,
                    profile_id VARCHAR(64) NOT NULL,
                    profile_version INT NOT NULL,
                    plan_id VARCHAR(64) NOT NULL,
                    plan_version INT NOT NULL,
                    topic_ids_json CLOB NOT NULL,
                    automatic_retry_count INT NOT NULL,
                    developer_retry_count INT NOT NULL,
                    processing_failure_count INT NOT NULL,
                    last_error_category VARCHAR(80),
                    created_at VARCHAR(40) NOT NULL,
                    updated_at VARCHAR(40) NOT NULL,
                    CONSTRAINT uq_preparation_session UNIQUE(session_id),
                    CONSTRAINT fk_preparation_work_session FOREIGN KEY(session_id)
                        REFERENCES interview_snapshot(session_id)
                )
                """);
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_preparation_work_session ON preparation_work(session_id)");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS question_bundle (
                    bundle_id VARCHAR(64) PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL,
                    issuer_work_id VARCHAR(128),
                    record_format_version INT NOT NULL DEFAULT 1,
                    question_id VARCHAR(64) NOT NULL,
                    bundle_json CLOB NOT NULL,
                    record_hash CHAR(64) NOT NULL,
                    canonical_sha256 CHAR(64) NOT NULL,
                    question_fingerprint CHAR(64) NOT NULL,
                    frozen_at VARCHAR(40) NOT NULL,
                    CONSTRAINT uq_question_bundle_question UNIQUE(session_id, question_id),
                    CONSTRAINT uq_question_bundle_issuer UNIQUE(session_id, issuer_work_id),
                    CONSTRAINT ck_question_bundle_new_issuer CHECK(record_format_version = 0 OR issuer_work_id IS NOT NULL),
                    CONSTRAINT uq_question_bundle_fingerprint UNIQUE(session_id, question_fingerprint),
                    CONSTRAINT fk_question_bundle_session FOREIGN KEY(session_id)
                        REFERENCES interview_snapshot(session_id)
                )
                """);
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_question_bundle_session ON question_bundle(session_id)");
        jdbc.execute("ALTER TABLE question_bundle ADD COLUMN IF NOT EXISTS issuer_work_id VARCHAR(128)");
        jdbc.execute("ALTER TABLE question_bundle ADD COLUMN IF NOT EXISTS record_format_version INT NOT NULL DEFAULT 0");
        jdbc.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_question_bundle_issuer_work ON question_bundle(session_id, issuer_work_id)");
        jdbc.execute("ALTER TABLE question_bundle ADD CONSTRAINT IF NOT EXISTS ck_question_bundle_new_issuer CHECK(record_format_version = 0 OR issuer_work_id IS NOT NULL)");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS model_invocation (
                    invocation_id VARCHAR(64) PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL,
                    work_id VARCHAR(64) NOT NULL,
                    producer_role VARCHAR(40) NOT NULL,
                    attempt_index INT NOT NULL,
                    provider VARCHAR(40) NOT NULL,
                    region VARCHAR(40) NOT NULL,
                    base_url_config_version VARCHAR(40) NOT NULL,
                    requested_model VARCHAR(120) NOT NULL,
                    actual_model VARCHAR(120),
                    model_config_version VARCHAR(40) NOT NULL,
                    prompt_version VARCHAR(40) NOT NULL,
                    contract_version VARCHAR(20) NOT NULL,
                    response_id VARCHAR(120),
                    finish_reason VARCHAR(40),
                    prompt_tokens INT,
                    completion_tokens INT,
                    total_tokens INT,
                    started_at VARCHAR(40) NOT NULL,
                    completed_at VARCHAR(40) NOT NULL,
                    duration_ms BIGINT NOT NULL,
                    http_status INT,
                    provider_error_code VARCHAR(120),
                    error_category VARCHAR(80),
                    input_refs_json CLOB NOT NULL,
                    CONSTRAINT uq_model_attempt UNIQUE(work_id, producer_role, attempt_index),
                    CONSTRAINT fk_model_invocation_session FOREIGN KEY(session_id) REFERENCES interview_snapshot(session_id)
                )
                """);
        jdbc.execute("ALTER TABLE model_invocation DROP CONSTRAINT IF EXISTS fk_model_invocation_work");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_model_invocation_work ON model_invocation(work_id)");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS state_integrity_incident (
                    incident_id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL,
                    reason_code VARCHAR(64) NOT NULL,
                    details VARCHAR(500) NOT NULL,
                    occurred_at VARCHAR(40) NOT NULL
                )
                """);
    }

    public void insertSession(InterviewSession session, String activeWorkId, long lastEventSequence, Instant now) {
        insertSessionForCandidate(FIXED_CANDIDATE_ID, session, activeWorkId, lastEventSequence, now);
    }

    public void insertSessionForCandidate(String candidateId, InterviewSession session, String activeWorkId,
                                          long lastEventSequence, Instant now) {
        transactions.executeWithoutResult(status -> {
            if (!claimCandidateSession(candidateId, session.sessionId(), now)) {
                throw new IllegalStateException("candidate already has an active session: " + candidateId);
            }
            insertSession(candidateId, session, activeWorkId, lastEventSequence, now,
                    true, FROZEN_PLAN_POLICY_V1);
            markCandidateSessionTerminalIfNeeded(session, now);
        });
    }

    /** Explicit compatibility entry point for pre-assessment-plan snapshots only. */
    public void insertLegacySession(InterviewSession session, String activeWorkId,
                                    long lastEventSequence, Instant now) {
        transactions.executeWithoutResult(status -> {
            if (!claimCandidateSession(FIXED_CANDIDATE_ID, session.sessionId(), now)) {
                throw new IllegalStateException("candidate already has an active session: " + FIXED_CANDIDATE_ID);
            }
            insertSession(FIXED_CANDIDATE_ID, session, activeWorkId, lastEventSequence, now,
                    false, LEGACY_UNPLANNED_POLICY_V0);
            markCandidateSessionTerminalIfNeeded(session, now);
        });
    }

    private void insertSession(String candidateId, InterviewSession session, String activeWorkId,
                               long lastEventSequence, Instant now,
                               boolean planRequired, String assessmentPolicyVersion) {
        requireCandidateId(candidateId);
        String json = codec.write(session);
        jdbc.update("""
                        INSERT INTO interview_snapshot(session_id, candidate_id, session_version, session_status, snapshot_json,
                            snapshot_hash, active_work_id, plan_required, assessment_policy_version,
                            last_event_sequence, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                session.sessionId(), candidateId, session.sessionVersion(), session.sessionStatus().name(), json,
                codec.hash(json), activeWorkId, planRequired, assessmentPolicyVersion,
                lastEventSequence, now.toString());
    }

    public void insertPreparationContext(PreparationContext context) {
        jdbc.update("""
                        INSERT INTO preparation_context(session_id, sanitized_resume_text, sanitized_jd_text,
                            language_hint, capability_catalog_version, resume_profile_json, interview_plan_json,
                            resume_contract_json, plan_contract_json, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, context.sessionId(), context.sanitizedResumeText(), context.sanitizedJdText(),
                context.languageHint().name(), context.capabilityCatalogVersion(),
                nullableJson(context.resumeProfile()), nullableJson(context.interviewPlan()),
                nullableJson(context.resumeContract()), nullableJson(context.planContract()),
                context.createdAt().toString(), context.updatedAt().toString());
    }

    public Optional<PreparationContext> findPreparationContext(String sessionId) {
        List<PreparationContext> values = jdbc.query(
                "SELECT * FROM preparation_context WHERE session_id=?", (rs, rowNum) ->
                        new PreparationContext(
                                rs.getString("session_id"), rs.getString("sanitized_resume_text"),
                                rs.getString("sanitized_jd_text"),
                                com.interviewagent.domain.LanguageHint.valueOf(rs.getString("language_hint")),
                                rs.getString("capability_catalog_version"),
                                nullableRead(rs.getString("resume_profile_json"),
                                        com.interviewagent.model.contract.v1.ResumeContract.Profile.class),
                                nullableRead(rs.getString("interview_plan_json"),
                                        com.interviewagent.model.contract.v1.PlanContract.InterviewPlan.class),
                                nullableEnvelope(rs.getString("resume_contract_json"),
                                        com.interviewagent.model.contract.v1.ResumeContract.Profile.class),
                                nullableEnvelope(rs.getString("plan_contract_json"),
                                        com.interviewagent.model.contract.v1.PlanContract.InterviewPlan.class),
                                Instant.parse(rs.getString("created_at")),
                                Instant.parse(rs.getString("updated_at"))), sessionId);
        return values.stream().findFirst();
    }

    public void savePreparationProfile(String sessionId,
                                       com.interviewagent.model.contract.v1.ContractEnvelope<
                                               com.interviewagent.model.contract.v1.ResumeContract.Profile> contract,
                                       Instant now) {
        int updated = jdbc.update("""
                        UPDATE preparation_context SET resume_profile_json=?, resume_contract_json=?, updated_at=?
                        WHERE session_id=?
                        """, codec.write(contract.result()), codec.write(contract), now.toString(), sessionId);
        if (updated != 1) {
            throw new StateIntegrityException("preparation context disappeared: " + sessionId);
        }
    }

    public void savePreparationPlan(String sessionId,
                                    com.interviewagent.model.contract.v1.ContractEnvelope<
                                            com.interviewagent.model.contract.v1.PlanContract.InterviewPlan> contract,
                                    Instant now) {
        int updated = jdbc.update("""
                        UPDATE preparation_context SET interview_plan_json=?, plan_contract_json=?, updated_at=?
                        WHERE session_id=?
                        """, codec.write(contract.result()), codec.write(contract), now.toString(), sessionId);
        if (updated != 1) {
            throw new StateIntegrityException("preparation context disappeared: " + sessionId);
        }
    }

    public void insertPreparationWork(PreparationWork work) {
        jdbc.update("""
                        INSERT INTO preparation_work(work_id, session_id, work_status, profile_id, profile_version,
                            plan_id, plan_version, topic_ids_json, automatic_retry_count, developer_retry_count,
                            processing_failure_count, last_error_category, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, work.workId(), work.sessionId(), work.status().name(), work.profileId(),
                work.profileVersion(), work.planId(), work.planVersion(), codec.write(work.topicIds()),
                work.automaticRetryCount(), work.developerRetryCount(), work.processingFailureCount(),
                work.lastErrorCategory(), work.createdAt().toString(), work.updatedAt().toString());
    }

    public void updatePreparationWork(PreparationWork work) {
        int updated = jdbc.update("""
                        UPDATE preparation_work SET work_status=?, automatic_retry_count=?, developer_retry_count=?,
                            processing_failure_count=?, last_error_category=?, updated_at=? WHERE work_id=?
                        """, work.status().name(), work.automaticRetryCount(), work.developerRetryCount(),
                work.processingFailureCount(), work.lastErrorCategory(), work.updatedAt().toString(), work.workId());
        if (updated != 1) {
            throw new StateIntegrityException("preparation work disappeared: " + work.workId());
        }
    }

    public Optional<PreparationWork> findPreparationWork(String workId) {
        List<PreparationWork> values = jdbc.query("SELECT * FROM preparation_work WHERE work_id=?",
                this::mapPreparationWork, workId);
        return values.stream().findFirst();
    }

    public Optional<PreparationWork> findPreparationWorkBySession(String sessionId) {
        List<PreparationWork> values = jdbc.query("SELECT * FROM preparation_work WHERE session_id=?",
                this::mapPreparationWork, sessionId);
        return values.stream().findFirst();
    }

    /** Insert-only by design. There is deliberately no update API for frozen bundles. */
    public void insertQuestionBundle(QuestionBundle bundle) {
        String json = codec.write(bundle);
        jdbc.update("""
                        INSERT INTO question_bundle(bundle_id, session_id, issuer_work_id, record_format_version,
                            question_id, bundle_json,
                            record_hash, canonical_sha256, question_fingerprint, frozen_at)
                        VALUES (?, ?, ?, 1, ?, ?, ?, ?, ?, ?)
                        """, bundle.bundleId(), bundle.sessionId(), bundle.issuerWorkId(),
                bundle.question().questionId(), json,
                codec.hash(json), bundle.canonicalSha256(), bundle.questionFingerprint(),
                bundle.frozenAt().toString());
    }

    public Optional<QuestionBundle> findQuestionBundleByIssuerWork(String sessionId, String issuerWorkId) {
        List<QuestionBundle> bundles = jdbc.query("""
                        SELECT bundle_json, record_hash, canonical_sha256 FROM question_bundle
                        WHERE session_id=? AND issuer_work_id=?
                        """, (rs, rowNum) -> readVerifiedBundle(rs), sessionId, issuerWorkId);
        return bundles.stream().findFirst();
    }

    public Optional<QuestionBundle> findQuestionBundle(String sessionId, String questionId) {
        List<QuestionBundle> bundles = jdbc.query("""
                        SELECT bundle_json, record_hash, canonical_sha256 FROM question_bundle
                        WHERE session_id=? AND question_id=?
                        """, (rs, rowNum) -> {
                    String json = rs.getString("bundle_json");
                    if (!codec.hash(json).equals(rs.getString("record_hash"))) {
                        throw new StateIntegrityException("question bundle record hash mismatch");
                    }
                    QuestionBundle bundle = codec.read(json, QuestionBundle.class);
                    if (!bundle.canonicalSha256().equals(rs.getString("canonical_sha256"))) {
                        throw new StateIntegrityException("question bundle canonical hash column mismatch");
                    }
                    return bundle;
                }, sessionId, questionId);
        return bundles.stream().findFirst();
    }

    public Optional<QuestionBundle> findPreparedInitialQuestionBundle(String sessionId) {
        List<QuestionBundle> bundles = jdbc.query("""
                        SELECT bundle_json, record_hash, canonical_sha256 FROM question_bundle
                        WHERE session_id=? ORDER BY frozen_at
                        """, (rs, rowNum) -> readVerifiedBundle(rs), sessionId);
        return bundles.stream()
                .filter(bundle -> bundle.question().trigger()
                        == com.interviewagent.domain.QuestionTrigger.INTERVIEW_START)
                .findFirst();
    }

    public List<String> listQuestionFingerprints(String sessionId) {
        return jdbc.query("SELECT question_fingerprint FROM question_bundle WHERE session_id=?",
                (rs, rowNum) -> rs.getString(1), sessionId);
    }

    private QuestionBundle readVerifiedBundle(ResultSet rs) throws SQLException {
        String json = rs.getString("bundle_json");
        if (!codec.hash(json).equals(rs.getString("record_hash"))) {
            throw new StateIntegrityException("question bundle record hash mismatch");
        }
        QuestionBundle bundle = codec.read(json, QuestionBundle.class);
        if (!bundle.canonicalSha256().equals(rs.getString("canonical_sha256"))) {
            throw new StateIntegrityException("question bundle canonical hash column mismatch");
        }
        return bundle;
    }

    public void updateSession(String sessionId, long expectedVersion, InterviewSession session,
                              String activeWorkId, long lastEventSequence, Instant now) {
        String json = codec.write(session);
        int updated = jdbc.update("""
                        UPDATE interview_snapshot
                        SET session_version=?, session_status=?, snapshot_json=?, snapshot_hash=?, active_work_id=?,
                            last_event_sequence=?, updated_at=?
                        WHERE session_id=? AND session_version=?
                        """,
                session.sessionVersion(), session.sessionStatus().name(), json, codec.hash(json), activeWorkId,
                lastEventSequence, now.toString(), sessionId, expectedVersion);
        if (updated != 1) {
            throw new OptimisticSnapshotLockException(sessionId, expectedVersion);
        }
        markCandidateSessionTerminalIfNeeded(session, now);
    }

    public void updateAuditSequence(String sessionId, long sessionVersion, long lastEventSequence, Instant now) {
        int updated = jdbc.update("""
                        UPDATE interview_snapshot SET last_event_sequence=?, updated_at=?
                        WHERE session_id=? AND session_version=?
                        """, lastEventSequence, now.toString(), sessionId, sessionVersion);
        if (updated != 1) {
            throw new OptimisticSnapshotLockException(sessionId, sessionVersion);
        }
    }

    public Optional<StoredSession> findSession(String sessionId) {
        List<StoredSession> values = jdbc.query("""
                        SELECT snapshot_json, snapshot_hash, active_work_id, last_event_sequence,
                               plan_required, assessment_policy_version
                        FROM interview_snapshot WHERE session_id=?
                        """,
                (resultSet, rowNum) -> new StoredSession(
                        codec.read(resultSet.getString("snapshot_json"), InterviewSession.class),
                        resultSet.getString("active_work_id"),
                        resultSet.getLong("last_event_sequence"),
                        resultSet.getString("snapshot_hash"),
                        resultSet.getBoolean("plan_required"),
                        resultSet.getString("assessment_policy_version")),
                sessionId);
        return values.stream().findFirst();
    }

    public Optional<StoredSession> findActiveSession() {
        return findActiveSessionByCandidateId(FIXED_CANDIDATE_ID);
    }

    public Optional<StoredSession> findActiveSessionByCandidateId(String candidateId) {
        requireCandidateId(candidateId);
        List<StoredSession> values = jdbc.query("""
                        SELECT snapshot_json, snapshot_hash, active_work_id, last_event_sequence,
                               plan_required, assessment_policy_version
                        FROM interview_snapshot
                        WHERE candidate_id=?
                          AND session_status NOT IN ('COMPLETED', 'TERMINATED', 'FAILED')
                        """,
                (resultSet, rowNum) -> new StoredSession(
                        codec.read(resultSet.getString("snapshot_json"), InterviewSession.class),
                        resultSet.getString("active_work_id"),
                        resultSet.getLong("last_event_sequence"),
                        resultSet.getString("snapshot_hash"),
                        resultSet.getBoolean("plan_required"),
                        resultSet.getString("assessment_policy_version")),
                candidateId);
        return values.stream().findFirst();
    }

    public Optional<String> findActiveSessionId(String candidateId) {
        requireCandidateId(candidateId);
        List<String> values = jdbc.queryForList("""
                SELECT session_id FROM candidate_session WHERE candidate_id=? AND terminal_at IS NULL
                """, String.class, candidateId);
        return values.stream().findFirst();
    }

    /**
     * Atomically reserves the candidate's single active-session slot. Repeating the same claim is idempotent.
     */
    public boolean claimCandidateSession(String candidateId, String sessionId, Instant now) {
        requireCandidateId(candidateId);
        if (sessionId == null || sessionId.isBlank() || now == null) {
            throw new IllegalArgumentException("sessionId and now are required");
        }
        Integer owned = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM candidate_session WHERE session_id=? AND candidate_id=?
                        """, Integer.class, sessionId, candidateId);
        if (owned != null && owned == 1) {
            return true;
        }
        try {
            return jdbc.update("""
                    INSERT INTO candidate_session(session_id, candidate_id, claimed_at, terminal_at)
                    VALUES (?, ?, ?, NULL)
                    """, sessionId, candidateId, now.toString()) == 1;
        } catch (DataIntegrityViolationException conflict) {
            return false;
        }
    }

    public boolean isSessionOwnedByCandidate(String sessionId, String candidateId) {
        requireCandidateId(candidateId);
        Integer count = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM candidate_session WHERE session_id=? AND candidate_id=?
                        """, Integer.class, sessionId, candidateId);
        return count != null && count == 1;
    }

    public boolean candidateOwnsSession(String candidateId, String sessionId) {
        return isSessionOwnedByCandidate(sessionId, candidateId);
    }

    public boolean deleteSession(String sessionId) {
        return deleteSessionForCandidate(FIXED_CANDIDATE_ID, sessionId);
    }

    /** Deletes the aggregate only when it belongs to the supplied candidate. */
    public boolean deleteSessionForCandidate(String candidateId, String sessionId) {
        requireCandidateId(candidateId);
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("sessionId must not be blank");
        }
        Boolean deleted = transactions.execute(status -> {
            Integer owned = jdbc.queryForObject("""
                            SELECT COUNT(*) FROM candidate_session WHERE session_id=? AND candidate_id=?
                            """, Integer.class, sessionId, candidateId);
            if (owned == null || owned != 1) {
                return false;
            }
            deleteSessionChildren(sessionId);
            jdbc.update("DELETE FROM interview_snapshot WHERE session_id=? AND candidate_id=?", sessionId, candidateId);
            return jdbc.update("DELETE FROM candidate_session WHERE session_id=? AND candidate_id=?",
                    sessionId, candidateId) == 1;
        });
        return Boolean.TRUE.equals(deleted);
    }

    public boolean deleteInterview(String candidateId, String sessionId) {
        return deleteSessionForCandidate(candidateId, sessionId);
    }

    /** Applies the default optional retention policy to all terminal sessions. */
    public int deleteExpiredTerminalSessions(Instant now) {
        return deleteTerminalSessionsUpdatedBefore(now.minus(DEFAULT_TERMINAL_RETENTION));
    }

    public int deleteTerminalSessionsUpdatedBefore(Instant cutoff) {
        if (cutoff == null) {
            throw new IllegalArgumentException("cutoff must not be null");
        }
        Integer deleted = transactions.execute(status -> {
            List<String> sessionIds = jdbc.queryForList("""
                            SELECT session_id FROM interview_snapshot
                            WHERE session_status IN ('COMPLETED', 'TERMINATED', 'FAILED') AND updated_at < ?
                            """, String.class, cutoff.toString());
            for (String sessionId : sessionIds) {
                deleteSessionChildren(sessionId);
            }
            if (sessionIds.isEmpty()) {
                return 0;
            }
            int snapshotCount = jdbc.update("""
                            DELETE FROM interview_snapshot
                            WHERE session_status IN ('COMPLETED', 'TERMINATED', 'FAILED') AND updated_at < ?
                            """, cutoff.toString());
            jdbc.update("""
                    DELETE FROM candidate_session c WHERE c.terminal_at IS NOT NULL
                      AND NOT EXISTS (SELECT 1 FROM interview_snapshot s WHERE s.session_id=c.session_id)
                    """);
            return snapshotCount;
        });
        return deleted == null ? 0 : deleted;
    }

    public int deleteExpiredInterviews(Instant cutoff) {
        return deleteTerminalSessionsUpdatedBefore(cutoff);
    }

    private void deleteSessionChildren(String sessionId) {
        jdbc.update("DELETE FROM model_invocation WHERE session_id=?", sessionId);
        jdbc.update("DELETE FROM idempotency_record WHERE session_id=?", sessionId);
        jdbc.update("DELETE FROM audit_event WHERE session_id=?", sessionId);
        jdbc.update("DELETE FROM turn_work WHERE session_id=?", sessionId);
        jdbc.update("DELETE FROM preparation_work WHERE session_id=?", sessionId);
        jdbc.update("DELETE FROM preparation_context WHERE session_id=?", sessionId);
        jdbc.update("DELETE FROM question_bundle WHERE session_id=?", sessionId);
        jdbc.update("DELETE FROM state_integrity_incident WHERE session_id=?", sessionId);
    }

    private void markCandidateSessionTerminalIfNeeded(InterviewSession session, Instant now) {
        if (session.terminal()) {
            jdbc.update("UPDATE candidate_session SET terminal_at=? WHERE session_id=? AND terminal_at IS NULL",
                    now.toString(), session.sessionId());
        }
    }

    /** Serializes audit-sequence allocation across application instances. Must run in a transaction. */
    public void lockSession(String sessionId) {
        jdbc.queryForObject("SELECT session_id FROM interview_snapshot WHERE session_id=? FOR UPDATE",
                String.class, sessionId);
    }

    public String readSnapshotJson(String sessionId) {
        return jdbc.queryForObject("SELECT snapshot_json FROM interview_snapshot WHERE session_id=?",
                String.class, sessionId);
    }

    public void appendAuditEvent(AuditEventContract event) {
        jdbc.update("""
                        INSERT INTO audit_event(event_id, session_id, sequence_no, event_type,
                            session_version_before, session_version_after, event_json, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                event.eventId(), event.sessionId(), event.sequence(), event.eventType().name(),
                event.sessionVersionBefore(), event.sessionVersionAfter(), codec.write(event),
                event.occurredAt().toString());
    }

    public List<AuditEventContract> listAuditEvents(String sessionId) {
        return jdbc.query("SELECT event_json FROM audit_event WHERE session_id=? ORDER BY sequence_no",
                (resultSet, rowNum) -> codec.read(resultSet.getString("event_json"), AuditEventContract.class),
                sessionId);
    }

    public void insertTurnWork(TurnWork work) {
        jdbc.update("""
                        INSERT INTO turn_work(work_id, session_id, question_id, base_session_version, command_type,
                            work_status, answer_json, evaluation_json, suggestion_json, decision_json,
                            generated_question_json, generated_bundle_id, generated_assessment_plan_id,
                            generation_owner, generation_lease_until, generation_epoch,
                            automatic_retry_count, developer_retry_count, processing_failure_count,
                            last_error_category, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                work.workId(), work.sessionId(), work.questionId(), work.baseSessionVersion(),
                work.commandType().name(), work.status().name(), codec.write(work.answer()),
                nullableJson(work.evaluation()), nullableJson(work.suggestion()), nullableJson(work.decision()),
                nullableJson(work.generatedQuestion()), work.generatedBundleId(), work.generatedAssessmentPlanId(),
                work.generationOwner(), nullableInstant(work.generationLeaseUntil()), work.generationEpoch(),
                work.automaticRetryCount(), work.developerRetryCount(),
                work.processingFailureCount(),
                work.lastErrorCategory(), work.createdAt().toString(), work.updatedAt().toString());
    }

    public void updateTurnWork(TurnWork work) {
        int updated = jdbc.update("""
                        UPDATE turn_work SET work_status=?, evaluation_json=?, suggestion_json=?, decision_json=?,
                            generated_question_json=?, generated_bundle_id=?, generated_assessment_plan_id=?,
                            generation_owner=?, generation_lease_until=?, generation_epoch=?,
                            developer_retry_count=?, processing_failure_count=?,
                            automatic_retry_count=?, last_error_category=?, updated_at=? WHERE work_id=?
                        """,
                work.status().name(), nullableJson(work.evaluation()), nullableJson(work.suggestion()),
                nullableJson(work.decision()), nullableJson(work.generatedQuestion()), work.generatedBundleId(),
                work.generatedAssessmentPlanId(), work.generationOwner(),
                nullableInstant(work.generationLeaseUntil()), work.generationEpoch(), work.developerRetryCount(),
                work.processingFailureCount(), work.automaticRetryCount(), work.lastErrorCategory(),
                work.updatedAt().toString(), work.workId());
        if (updated != 1) {
            throw new StateIntegrityException("turn work disappeared: " + work.workId());
        }
    }

    public boolean updateTurnWorkIfStatus(TurnWork work, TurnWorkStatus expectedStatus) {
        int updated = jdbc.update("""
                        UPDATE turn_work SET work_status=?, evaluation_json=?, suggestion_json=?, decision_json=?,
                            generated_question_json=?, generated_bundle_id=?, generated_assessment_plan_id=?,
                            generation_owner=?, generation_lease_until=?, generation_epoch=?,
                            developer_retry_count=?, processing_failure_count=?, automatic_retry_count=?,
                            last_error_category=?, updated_at=? WHERE work_id=? AND work_status=?
                        """,
                work.status().name(), nullableJson(work.evaluation()), nullableJson(work.suggestion()),
                nullableJson(work.decision()), nullableJson(work.generatedQuestion()), work.generatedBundleId(),
                work.generatedAssessmentPlanId(), work.generationOwner(),
                nullableInstant(work.generationLeaseUntil()), work.generationEpoch(), work.developerRetryCount(),
                work.processingFailureCount(),
                work.automaticRetryCount(), work.lastErrorCategory(), work.updatedAt().toString(), work.workId(),
                expectedStatus.name());
        return updated == 1;
    }

    public boolean claimQuestionGeneration(String workId, String owner, long expectedEpoch,
                                           Instant leaseUntil, Instant now) {
        return jdbc.update("""
                        UPDATE turn_work SET work_status='QUESTION_GENERATING', generation_owner=?,
                            generation_lease_until=?, generation_epoch=?, updated_at=?
                        WHERE work_id=? AND work_status='DECIDED' AND generation_epoch=?
                        """, owner, leaseUntil.toString(), expectedEpoch + 1, now.toString(),
                workId, expectedEpoch) == 1;
    }

    public boolean takeoverExpiredQuestionGeneration(String workId, String owner, long expectedEpoch,
                                                       Instant leaseUntil, Instant now) {
        // Instant strings can have different fractional precision, so SQL lexical comparison is unsafe.
        // Parse the observed value, then include that exact value and the epoch in the fencing CAS.
        List<String> observedLeases = jdbc.query("""
                        SELECT generation_lease_until FROM turn_work
                        WHERE work_id=? AND work_status='QUESTION_GENERATING' AND generation_epoch=?
                        """, (rs, rowNum) -> rs.getString("generation_lease_until"), workId, expectedEpoch);
        if (observedLeases.isEmpty() || observedLeases.getFirst() == null
                || Instant.parse(observedLeases.getFirst()).isAfter(now)) {
            return false;
        }
        String expiredLease = observedLeases.getFirst();
        return jdbc.update("""
                        UPDATE turn_work SET generation_owner=?, generation_lease_until=?,
                            generation_epoch=?, updated_at=?
                        WHERE work_id=? AND work_status='QUESTION_GENERATING' AND generation_epoch=?
                            AND generation_lease_until=?
                        """, owner, leaseUntil.toString(), expectedEpoch + 1, now.toString(),
                workId, expectedEpoch, expiredLease) == 1;
    }

    public boolean updateTurnWorkIfGenerationLease(TurnWork work, String owner, long epoch) {
        int updated = jdbc.update("""
                        UPDATE turn_work SET work_status=?, evaluation_json=?, suggestion_json=?, decision_json=?,
                            generated_question_json=?, generated_bundle_id=?, generated_assessment_plan_id=?,
                            generation_owner=?, generation_lease_until=?, generation_epoch=?,
                            developer_retry_count=?, processing_failure_count=?, automatic_retry_count=?,
                            last_error_category=?, updated_at=?
                        WHERE work_id=? AND work_status='QUESTION_GENERATING'
                            AND generation_owner=? AND generation_epoch=?
                        """, work.status().name(), nullableJson(work.evaluation()), nullableJson(work.suggestion()),
                nullableJson(work.decision()), nullableJson(work.generatedQuestion()), work.generatedBundleId(),
                work.generatedAssessmentPlanId(), work.generationOwner(),
                nullableInstant(work.generationLeaseUntil()), work.generationEpoch(), work.developerRetryCount(),
                work.processingFailureCount(), work.automaticRetryCount(), work.lastErrorCategory(),
                work.updatedAt().toString(), work.workId(), owner, epoch);
        return updated == 1;
    }

    public void lockTurnWork(String workId) {
        jdbc.queryForObject("SELECT work_id FROM turn_work WHERE work_id=? FOR UPDATE", String.class, workId);
    }

    public void saveEvaluationContracts(String workId, Object evaluationContract, Object suggestionContract) {
        int updated = jdbc.update("""
                        UPDATE turn_work SET evaluation_contract_json=?, suggestion_contract_json=? WHERE work_id=?
                        """, nullableJson(evaluationContract), nullableJson(suggestionContract), workId);
        if (updated != 1) {
            throw new StateIntegrityException("turn work disappeared while saving evaluation contracts: " + workId);
        }
    }

    public void saveQuestionContract(String workId, Object questionContract) {
        int updated = jdbc.update("UPDATE turn_work SET generated_question_contract_json=? WHERE work_id=?",
                nullableJson(questionContract), workId);
        if (updated != 1) {
            throw new StateIntegrityException("turn work disappeared while saving question contract: " + workId);
        }
    }

    public void insertModelInvocation(ModelInvocationRecord record) {
        ModelInvocationMetadata metadata = record.metadata();
        ModelTokenUsage usage = metadata.tokenUsage();
        jdbc.update("""
                        INSERT INTO model_invocation(invocation_id, session_id, work_id, producer_role,
                            attempt_index, provider, region, base_url_config_version, requested_model, actual_model,
                            model_config_version, prompt_version, contract_version, response_id, finish_reason,
                            prompt_tokens, completion_tokens, total_tokens, started_at, completed_at, duration_ms,
                            http_status, provider_error_code, error_category, input_refs_json)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, record.invocationId(), record.sessionId(), record.workId(), record.producerRole().name(),
                metadata.attemptIndex(), metadata.provider(), metadata.region(), metadata.baseUrlConfigVersion(),
                metadata.requestedModel(), metadata.actualModel(), metadata.modelConfigVersion(),
                metadata.promptVersion(), metadata.contractVersion(), metadata.responseId(), metadata.finishReason(),
                usage.promptTokens(), usage.completionTokens(), usage.totalTokens(), metadata.startedAt().toString(),
                metadata.completedAt().toString(), metadata.durationMs(), metadata.httpStatus(),
                bounded(metadata.providerErrorCode(), 120),
                record.errorCategory() == null ? null : record.errorCategory().name(), codec.write(record.inputRefs()));
    }

    public boolean modelInvocationExists(String invocationId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM model_invocation WHERE invocation_id=?", Integer.class, invocationId);
        return count != null && count > 0;
    }

    public int nextModelAttemptIndex(String workId, ProducerRole producerRole) {
        Integer count = jdbc.queryForObject("""
                        SELECT COUNT(*) FROM model_invocation WHERE work_id=? AND producer_role=?
                        """, Integer.class, workId, producerRole.name());
        return count == null ? 0 : count;
    }

    public List<ModelInvocationRecord> listModelInvocations(String workId) {
        return jdbc.query("""
                        SELECT * FROM model_invocation WHERE work_id=? ORDER BY started_at, producer_role, attempt_index
                        """, (rs, rowNum) -> {
                    ModelTokenUsage usage = new ModelTokenUsage(nullableInt(rs, "prompt_tokens"),
                            nullableInt(rs, "completion_tokens"), nullableInt(rs, "total_tokens"));
                    ModelInvocationMetadata metadata = new ModelInvocationMetadata(
                            rs.getString("provider"), rs.getString("region"),
                            rs.getString("base_url_config_version"), rs.getString("requested_model"),
                            rs.getString("actual_model"), rs.getString("model_config_version"),
                            rs.getString("prompt_version"), rs.getString("contract_version"),
                            rs.getString("response_id"), rs.getString("finish_reason"), usage,
                            Instant.parse(rs.getString("started_at")), Instant.parse(rs.getString("completed_at")),
                            rs.getInt("attempt_index"), nullableInt(rs, "http_status"),
                            rs.getString("provider_error_code"));
                    String category = rs.getString("error_category");
                    List<ContractRef> inputRefs = codec.readList(rs.getString("input_refs_json"), ContractRef.class);
                    return new ModelInvocationRecord(rs.getString("invocation_id"), rs.getString("session_id"),
                            rs.getString("work_id"), ProducerRole.valueOf(rs.getString("producer_role")), metadata,
                            category == null ? null : com.interviewagent.model.gateway.ModelErrorCategory.valueOf(category),
                            inputRefs);
                }, workId);
    }

    public Optional<TurnWork> findTurnWork(String workId) {
        List<TurnWork> values = jdbc.query("SELECT * FROM turn_work WHERE work_id=?", this::mapTurnWork, workId);
        return values.stream().findFirst();
    }

    public Optional<TurnWork> findTurnWorkBySessionAndQuestion(String sessionId, String questionId) {
        List<TurnWork> values = jdbc.query("SELECT * FROM turn_work WHERE session_id=? AND question_id=?",
                this::mapTurnWork, sessionId, questionId);
        return values.stream().findFirst();
    }

    public void insertIdempotency(IdempotencyRecord record) {
        jdbc.update("""
                        INSERT INTO idempotency_record(session_id, command_type, idempotency_key,
                            request_fingerprint, record_status, work_id, response_json, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                record.sessionId(), record.commandType().name(), record.idempotencyKey(),
                record.requestFingerprint(), record.status().name(), record.workId(), record.responseJson(),
                record.createdAt().toString(), record.updatedAt().toString());
    }

    public Optional<IdempotencyRecord> findIdempotency(String sessionId, InterviewCommandType commandType,
                                                       String idempotencyKey) {
        List<IdempotencyRecord> values = jdbc.query("""
                        SELECT * FROM idempotency_record
                        WHERE session_id=? AND command_type=? AND idempotency_key=?
                        """, this::mapIdempotency, sessionId, commandType.name(), idempotencyKey);
        return values.stream().findFirst();
    }

    public void completeIdempotencyByWork(String workId, InterviewCommandResult response, Instant now) {
        completeIdempotencyResponseByWork(workId, response, now);
    }

    public void completeIdempotencyResponseByWork(String workId, Object response, Instant now) {
        int updated = jdbc.update("""
                        UPDATE idempotency_record SET record_status='COMPLETED', response_json=?, updated_at=?
                        WHERE work_id=?
                        """, codec.write(response), now.toString(), workId);
        if (updated < 1) {
            throw new StateIntegrityException("no idempotency record references work: " + workId);
        }
    }

    public void completeIdempotency(String sessionId, InterviewCommandType type, String key,
                                    InterviewCommandResult response, Instant now) {
        completeIdempotencyResponse(sessionId, type, key, response, now);
    }

    public void completeIdempotencyResponse(String sessionId, InterviewCommandType type, String key,
                                            Object response, Instant now) {
        int updated = jdbc.update("""
                        UPDATE idempotency_record SET record_status='COMPLETED', response_json=?, updated_at=?
                        WHERE session_id=? AND command_type=? AND idempotency_key=?
                        """, codec.write(response), now.toString(), sessionId, type.name(), key);
        if (updated != 1) {
            throw new StateIntegrityException("idempotency record disappeared for " + type);
        }
    }

    public InterviewCommandResult readCommandResult(String responseJson) {
        return codec.read(responseJson, InterviewCommandResult.class);
    }

    public long countRows(String tableName) {
        if (!List.of("interview_snapshot", "audit_event", "turn_work", "idempotency_record", "question_bundle",
                "state_integrity_incident", "model_invocation", "preparation_context",
                "preparation_work", "candidate_session").contains(tableName)) {
            throw new IllegalArgumentException("unsupported table");
        }
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM " + tableName, Long.class);
        return count == null ? 0 : count;
    }

    public void shutdown() {
        jdbc.execute("SHUTDOWN");
    }

    public void recordIntegrityIncident(String sessionId, String details, Instant now) {
        String bounded = details == null ? "unknown integrity error"
                : details.substring(0, Math.min(details.length(), 500));
        jdbc.update("""
                        INSERT INTO state_integrity_incident(session_id, reason_code, details, occurred_at)
                        VALUES (?, 'STATE_INTEGRITY_ERROR', ?, ?)
                        """, sessionId, bounded, now.toString());
    }

    private TurnWork mapTurnWork(ResultSet rs, int rowNum) throws SQLException {
        return new TurnWork(
                rs.getString("work_id"), rs.getString("session_id"), rs.getString("question_id"),
                rs.getLong("base_session_version"), InterviewCommandType.valueOf(rs.getString("command_type")),
                TurnWorkStatus.valueOf(rs.getString("work_status")),
                codec.read(rs.getString("answer_json"), com.interviewagent.domain.InterviewAnswer.class),
                readNullable(rs, "evaluation_json", com.interviewagent.domain.AnswerEvaluation.class),
                readNullable(rs, "suggestion_json", com.interviewagent.domain.ActionSuggestion.class),
                readNullable(rs, "decision_json", com.interviewagent.domain.FinalActionDecision.class),
                readNullable(rs, "generated_question_json", com.interviewagent.domain.InterviewQuestion.class),
                rs.getString("generated_bundle_id"), rs.getString("generated_assessment_plan_id"),
                rs.getString("generation_owner"), nullableInstant(rs.getString("generation_lease_until")),
                rs.getLong("generation_epoch"),
                rs.getInt("automatic_retry_count"), rs.getInt("developer_retry_count"),
                rs.getInt("processing_failure_count"),
                rs.getString("last_error_category"), Instant.parse(rs.getString("created_at")),
                Instant.parse(rs.getString("updated_at")));
    }

    private PreparationWork mapPreparationWork(ResultSet rs, int rowNum) throws SQLException {
        return new PreparationWork(
                rs.getString("work_id"), rs.getString("session_id"),
                PreparationWorkStatus.valueOf(rs.getString("work_status")),
                rs.getString("profile_id"), rs.getInt("profile_version"),
                rs.getString("plan_id"), rs.getInt("plan_version"),
                codec.readList(rs.getString("topic_ids_json"), String.class),
                rs.getInt("automatic_retry_count"), rs.getInt("developer_retry_count"),
                rs.getInt("processing_failure_count"), rs.getString("last_error_category"),
                Instant.parse(rs.getString("created_at")), Instant.parse(rs.getString("updated_at")));
    }

    private IdempotencyRecord mapIdempotency(ResultSet rs, int rowNum) throws SQLException {
        return new IdempotencyRecord(
                rs.getString("session_id"), InterviewCommandType.valueOf(rs.getString("command_type")),
                rs.getString("idempotency_key"), rs.getString("request_fingerprint"),
                IdempotencyStatus.valueOf(rs.getString("record_status")), rs.getString("work_id"),
                rs.getString("response_json"), Instant.parse(rs.getString("created_at")),
                Instant.parse(rs.getString("updated_at")));
    }

    private <T> T readNullable(ResultSet rs, String column, Class<T> type) throws SQLException {
        String json = rs.getString(column);
        return json == null ? null : codec.read(json, type);
    }

    private String nullableJson(Object value) {
        return value == null ? null : codec.write(value);
    }

    private String nullableInstant(Instant value) {
        return value == null ? null : value.toString();
    }

    private Instant nullableInstant(String value) {
        return value == null ? null : Instant.parse(value);
    }

    private <T> T nullableRead(String json, Class<T> type) {
        return json == null ? null : codec.read(json, type);
    }

    private <T> com.interviewagent.model.contract.v1.ContractEnvelope<T> nullableEnvelope(
            String json, Class<T> resultType) {
        return json == null ? null : codec.readEnvelope(json, resultType);
    }

    private Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private String bounded(String value, int maxLength) {
        return value == null ? null : value.substring(0, Math.min(value.length(), maxLength));
    }

    private void requireCandidateId(String candidateId) {
        if (candidateId == null || candidateId.isBlank() || candidateId.length() > 64) {
            throw new IllegalArgumentException("candidateId must contain 1 to 64 characters");
        }
    }
}

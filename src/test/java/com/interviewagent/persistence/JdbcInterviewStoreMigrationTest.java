package com.interviewagent.persistence;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JdbcInterviewStoreMigrationTest {

    @Test
    void legacyBundleRowsRemainReadableButNewFormatRowsRequireIssuerWorkId() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:legacy-bundle-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.execute("""
                CREATE TABLE question_bundle (
                    bundle_id VARCHAR(64) PRIMARY KEY,
                    session_id VARCHAR(64) NOT NULL,
                    question_id VARCHAR(64) NOT NULL,
                    bundle_json CLOB NOT NULL,
                    record_hash CHAR(64) NOT NULL,
                    canonical_sha256 CHAR(64) NOT NULL,
                    question_fingerprint CHAR(64) NOT NULL,
                    frozen_at VARCHAR(40) NOT NULL
                )
                """);
        jdbc.update("""
                        INSERT INTO question_bundle(bundle_id, session_id, question_id, bundle_json,
                            record_hash, canonical_sha256, question_fingerprint, frozen_at)
                        VALUES ('legacy-bundle', 'legacy-session', 'legacy-question', '{}', ?, ?, ?,
                            '2026-08-02T00:00:00Z')
                        """, "0".repeat(64), "1".repeat(64), "2".repeat(64));

        JdbcInterviewStore store = new JdbcInterviewStore(source, new PersistenceJsonCodec());
        store.initializeSchema();

        assertThat(jdbc.queryForObject(
                "SELECT record_format_version FROM question_bundle WHERE bundle_id='legacy-bundle'",
                Integer.class)).isZero();
        assertThat(jdbc.queryForObject(
                "SELECT issuer_work_id FROM question_bundle WHERE bundle_id='legacy-bundle'",
                String.class)).isNull();
        assertThatThrownBy(() -> jdbc.update("""
                        INSERT INTO question_bundle(bundle_id, session_id, issuer_work_id,
                            record_format_version, question_id, bundle_json, record_hash,
                            canonical_sha256, question_fingerprint, frozen_at)
                        VALUES ('invalid-new', 'session-new', NULL, 1, 'question-new', '{}', ?, ?, ?,
                            '2026-08-02T00:00:00Z')
                        """, "3".repeat(64), "4".repeat(64), "5".repeat(64)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}

package com.interviewagent.application;

import com.interviewagent.domain.*;
import com.interviewagent.persistence.PersistenceJsonCodec;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegacyQuestionBundleCompatibilityTest {
    private final PersistenceJsonCodec codec = new PersistenceJsonCodec();
    private static final Instant FROZEN_AT = Instant.parse("2026-08-01T00:00:00Z");

    @Test
    void legacyBundleWithCatalogLabelsAndOldCapabilityDimensionUniquenessStillRoundTripsAndVerifies() {
        InterviewQuestion question = question();
        QuestionAssessmentPlan plan = new QuestionAssessmentPlan(
                "assessment-plan-legacy", question.questionId(), AssessmentMode.FROZEN_PLAN,
                List.of("data.redis.cache", "data.mysql.transaction"),
                List.of(
                        new AssessmentCriterion("required-redis", "private redis mechanism",
                                "data.redis.cache", QuestionPurpose.FILL_REQUIRED_GAP,
                                SafeFocusDimension.MECHANISM, "Redis 缓存"),
                        new AssessmentCriterion("required-mysql", "private MVCC mechanism",
                                "data.mysql.transaction", QuestionPurpose.FILL_REQUIRED_GAP,
                                SafeFocusDimension.MECHANISM, "MySQL 事务与 MVCC")),
                List.of(), QuestionBundleSource.MODEL_DRAFT_VALIDATED,
                QuestionOriginType.DYNAMIC_MODEL_DRAFT, "legacy-work", 1, 1, FROZEN_AT);
        String fingerprint = QuestionBundleIssuer.questionFingerprint(question.questionText());
        LegacyIntegrityPayload payload = new LegacyIntegrityPayload(
                "bundle-legacy", "session-legacy", "legacy-work", question, plan,
                QuestionBundleSource.MODEL_DRAFT_VALIDATED, FROZEN_AT, fingerprint);
        QuestionBundle bundle = new QuestionBundle(
                payload.bundleId(), payload.sessionId(), payload.issuerWorkId(), question, plan,
                payload.source(), FROZEN_AT, fingerprint, codec.fingerprint(payload));

        String literalPersistedJson = codec.write(bundle);
        assertThat(literalPersistedJson).contains("MySQL 事务与 MVCC", "capabilityLabel");
        QuestionBundle restored = codec.read(literalPersistedJson, QuestionBundle.class);

        QuestionBundleIssuer.verify(restored, codec);
        assertThat(codec.write(restored)).isEqualTo(literalPersistedJson);
    }

    @Test
    void mixedLegacyAndCurrentCriterionFormatsAreRejected() {
        InterviewQuestion question = question();
        QuestionAssessmentPlan mixed = new QuestionAssessmentPlan(
                "assessment-plan-mixed", question.questionId(), AssessmentMode.FROZEN_PLAN,
                List.of("data.redis.cache", "data.mysql.transaction"),
                List.of(
                        new AssessmentCriterion("required-old", "old", "data.redis.cache",
                                QuestionPurpose.FILL_REQUIRED_GAP, SafeFocusDimension.MECHANISM, "Redis 缓存"),
                        new AssessmentCriterion("required-new", "new", "data.mysql.transaction",
                                QuestionPurpose.FILL_REQUIRED_GAP, SafeFocusDimension.RECOVERY, null)),
                List.of(), QuestionBundleSource.MODEL_DRAFT_VALIDATED,
                QuestionOriginType.DYNAMIC_MODEL_DRAFT, "mixed-work", 1, 1, FROZEN_AT);
        QuestionBundle bundle = new QuestionBundle(
                "bundle-mixed", "session-mixed", "mixed-work", question, mixed,
                QuestionBundleSource.MODEL_DRAFT_VALIDATED, FROZEN_AT,
                QuestionBundleIssuer.questionFingerprint(question.questionText()), "0".repeat(64));

        assertThatThrownBy(() -> QuestionBundleIssuer.verify(bundle, codec))
                .isInstanceOf(DomainRuleViolation.class)
                .hasMessageContaining("mixes legacy and current");
    }

    private InterviewQuestion question() {
        return new InterviewQuestion(
                "question-legacy", "请说明事务一致性的核心机制。", QuestionKind.DYNAMIC_FOLLOW_UP,
                QuestionTrigger.FOLLOW_UP, "topic-legacy", Difficulty.INTERMEDIATE,
                List.of("CAPABILITY:data.redis.cache", "CAPABILITY:data.mysql.transaction"),
                List.of("CAPABILITY:data.redis.cache", "CAPABILITY:data.mysql.transaction"));
    }

    /** Field order/names intentionally mirror the historical issuer canonical payload. */
    private record LegacyIntegrityPayload(
            String bundleId,
            String sessionId,
            String issuerWorkId,
            InterviewQuestion question,
            QuestionAssessmentPlan assessmentPlan,
            QuestionBundleSource source,
            Instant frozenAt,
            String questionFingerprint
    ) {
    }
}

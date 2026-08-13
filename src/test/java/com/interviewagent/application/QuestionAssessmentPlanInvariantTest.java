package com.interviewagent.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.audit.ReasonCode;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v2.EvaluationContract;
import com.interviewagent.model.contract.v2.QuestionContract;
import com.interviewagent.persistence.JdbcInterviewStore;
import com.interviewagent.persistence.PersistenceJsonCodec;
import com.interviewagent.persistence.StateIntegrityException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QuestionAssessmentPlanInvariantTest {
    private static final Instant NOW = Instant.parse("2026-08-02T01:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private final PersistenceJsonCodec codec = new PersistenceJsonCodec();
    private final AtomicInteger ids = new AtomicInteger();
    private final QuestionBundleIssuer issuer = new QuestionBundleIssuer(
            prefix -> prefix + '-' + ids.incrementAndGet(), CLOCK, codec);

    @Test
    void bundleIsAtomicBackendSignedInsertOnlyAndHashProtected() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                "jdbc:h2:mem:bundle-integrity;DB_CLOSE_DELAY=-1", "sa", "");
        JdbcInterviewStore store = new JdbcInterviewStore(source, codec);
        store.initializeSchema();
        InterviewSession ready = readySession();
        store.insertSession(ready, null, 0, NOW);

        assertThatThrownBy(() -> issuer.issue(ready.sessionId(), "work-incomplete",
                new QuestionBundleDraft(question(), null), List.of("data.redis.cache"),
                QuestionBundleSource.MODEL_DRAFT_VALIDATED, QuestionOriginType.DYNAMIC_MODEL_DRAFT,
                "question-prior", 1, Set.of()))
                .isInstanceOf(DomainRuleViolation.class)
                .hasMessageContaining("generated together");
        assertThat(store.countRows("question_bundle")).isZero();

        QuestionBundle bundle = issuer.issue(ready.sessionId(), "work-valid", validDraft(),
                List.of("data.redis.cache"), QuestionBundleSource.MODEL_DRAFT_VALIDATED,
                QuestionOriginType.DYNAMIC_MODEL_DRAFT, "question-prior", 1, Set.of());
        store.insertQuestionBundle(bundle);

        assertThat(store.findQuestionBundle(ready.sessionId(), question().questionId())).contains(bundle);
        assertThat(bundle.assessmentPlan().assessmentPlanId()).startsWith("assessment-plan-");
        assertThat(bundle.frozenAt()).isEqualTo(NOW);
        issuer.verify(bundle);
        assertThatThrownBy(() -> store.insertQuestionBundle(bundle))
                .isInstanceOf(DataIntegrityViolationException.class);

        new JdbcTemplate(source).update("UPDATE question_bundle SET record_hash=? WHERE bundle_id=?",
                "0".repeat(64), bundle.bundleId());
        assertThatThrownBy(() -> store.findQuestionBundle(ready.sessionId(), question().questionId()))
                .isInstanceOf(StateIntegrityException.class)
                .hasMessageContaining("record hash mismatch");
        store.shutdown();
    }

    @Test
    void crossCapabilityDuplicateFingerprintAndCuePurposeMismatchAreRejected() {
        var crossCapability = new QuestionAssessmentPlanDraft(
                List.of(new QuestionAssessmentPlanDraft.CriterionDraft(
                        "必须说明事务边界", "data.mysql.transaction", SafeFocusDimension.BOUNDARY)), List.of());
        assertThatThrownBy(() -> issuer.issue("session-001", "work-cross",
                new QuestionBundleDraft(question(), crossCapability), List.of("data.redis.cache"),
                QuestionBundleSource.MODEL_DRAFT_VALIDATED, QuestionOriginType.DYNAMIC_MODEL_DRAFT,
                "question-prior", 1, Set.of()))
                .isInstanceOf(DomainRuleViolation.class)
                .hasMessageContaining("capability scope");
        assertThatThrownBy(() -> issuer.issue("session-001", "work-duplicate", validDraft(),
                List.of("data.redis.cache"), QuestionBundleSource.MODEL_DRAFT_VALIDATED,
                QuestionOriginType.DYNAMIC_MODEL_DRAFT, "question-prior", 1,
                Set.of(QuestionBundleIssuer.questionFingerprint(question().questionText()))))
                .isInstanceOf(DomainRuleViolation.class)
                .hasMessageContaining("fingerprint");

        QuestionAssessmentPlan invalidPurpose = new QuestionAssessmentPlan(
                "plan-1", question().questionId(), AssessmentMode.FROZEN_PLAN,
                List.of("data.redis.cache"),
                List.of(new AssessmentCriterion("required-1", "失败路径", "data.redis.cache",
                        QuestionPurpose.ADD_CONSTRAINT, SafeFocusDimension.FAILURE_MODE, "Redis 缓存")), List.of(),
                QuestionBundleSource.MODEL_DRAFT_VALIDATED, QuestionOriginType.DYNAMIC_MODEL_DRAFT,
                "work-1", 1, 1, NOW);
        AnswerEvaluation evaluation = partialEvaluation("required-1");
        FinalActionDecision decision = new DecisionPolicy().decide(decisionContext(), evaluation);
        assertThatThrownBy(() -> new SafeFollowUpCueResolver().resolve(decision, evaluation, invalidPurpose))
                .isInstanceOf(DomainRuleViolation.class)
                .hasMessageContaining("purpose mismatch");
    }

    @Test
    void legacyQuestionCanBeEvaluatedButNeverFillRequiredGap() {
        AnswerEvaluation evaluation = partialEvaluation("invented-required-ref");

        FinalActionDecision planned = new DecisionPolicy().decide(
                decisionContext(), evaluation, AssessmentMode.FROZEN_PLAN);
        FinalActionDecision legacy = new DecisionPolicy().decide(
                decisionContext(), evaluation, AssessmentMode.LEGACY_UNPLANNED);

        assertThat(planned.questionPurpose()).isEqualTo(QuestionPurpose.FILL_REQUIRED_GAP);
        assertThat(legacy.questionPurpose()).isNotEqualTo(QuestionPurpose.FILL_REQUIRED_GAP);
    }

    @Test
    void duplicateRequiredDimensionIsRejectedGloballyEvenAcrossCapabilities() {
        QuestionAssessmentPlanDraft.CriterionDraft first =
                new QuestionAssessmentPlanDraft.CriterionDraft(
                        "Explain the cache failure path", "data.redis.cache",
                        SafeFocusDimension.FAILURE_MODE);
        QuestionAssessmentPlanDraft.CriterionDraft duplicate =
                new QuestionAssessmentPlanDraft.CriterionDraft(
                        "Explain another transaction failure scenario", "data.mysql.transaction",
                        SafeFocusDimension.FAILURE_MODE);

        assertThatThrownBy(() -> issuer.issue("session-001", "work-duplicate-dimension",
                new QuestionBundleDraft(question(),
                        new QuestionAssessmentPlanDraft(List.of(first, duplicate), List.of())),
                List.of("data.redis.cache", "data.mysql.transaction"), QuestionBundleSource.MODEL_DRAFT_VALIDATED,
                QuestionOriginType.DYNAMIC_MODEL_DRAFT, "question-prior", 1, Set.of()))
                .isInstanceOf(DomainRuleViolation.class)
                .hasMessageContaining("globally unique focus dimensions");
    }

    @Test
    void evaluatorGetsPrecisePlanButGeneratorOnlyGetsSafeCueAndGoldNeverLeaks() {
        StructuredPromptTemplates templates = new StructuredPromptTemplates();
        ContractRef capability = new ContractRef(ContractRef.RefType.CAPABILITY, "data.redis.cache", null);
        EvaluationContract.Input evaluationInput = new EvaluationContract.Input(
                new EvaluationContract.TopicContext("topic-001", "缓存一致性", Difficulty.INTERMEDIATE,
                        List.of("data.redis.cache")),
                new EvaluationContract.QuestionContext(question().questionId(), question().questionText(),
                        QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START, List.of(capability),
                        List.of("required-1")),
                new EvaluationContract.AnswerContext("answer-1", AnswerStatus.NORMAL, "先更新数据库"),
                List.of(), List.of(),
                List.of(new EvaluationContract.CapabilityContext(
                        "data.redis.cache", "缓存", "缓存一致性")),
                List.of(new EvaluationContract.RequiredPointContext(
                        "required-1", "PRECISE_REQUIRED_SENTINEL", "data.redis.cache")),
                List.of(new EvaluationContract.OptionalDepthPointContext(
                        "optional-1", "OPTIONAL_DEPTH_SENTINEL", "data.redis.cache")),
                AssessmentMode.FROZEN_PLAN, 0, false);
        String evaluationPrompt = templates.evaluation("op-eval", evaluationInput).userPrompt();

        QuestionContract.Input questionInput = new QuestionContract.Input(
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP, Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE,
                ReasonCode.REQUIRED_POINT_MISSING, false, false,
                SafeFocusDimension.RECOVERY, "候选人已经看到的当前原题？", List.of(),
                new QuestionContract.OutputPolicy("ZH-CN", 300, true, List.of("正确答案")),
                DynamicAction.FOLLOW_UP);
        String questionPrompt = templates.question("op-question", List.of(),
                questionInput).userPrompt();

        assertThat(evaluationPrompt).contains("PRECISE_REQUIRED_SENTINEL", "OPTIONAL_DEPTH_SENTINEL")
                .doesNotContain("expectedMissingPoints");
        assertThat(questionPrompt).contains("候选人已经看到的当前原题？")
                .doesNotContain("PRECISE_REQUIRED_SENTINEL", "OPTIONAL_DEPTH_SENTINEL",
                        "expectedMissingPoints");
        assertThat(countOccurrences(questionPrompt, "候选人已经看到的当前原题？")).isEqualTo(1);
        assertThat(codec.write(new InterviewCommandResult(readySession(), false, null, true)))
                .doesNotContain("assessmentPlan", "PRECISE_REQUIRED_SENTINEL");
    }

    @Test
    void safeFocusDistinguishesRecoveryFromConcurrencyAndClarificationHasNoKnowledgeFocus() {
        AssessmentCriterion recovery = new AssessmentCriterion(
                "required-recovery", "PRIVATE_RECOVERY_CRITERION", "data.redis.cache",
                QuestionPurpose.FILL_REQUIRED_GAP, SafeFocusDimension.RECOVERY, null);
        AssessmentCriterion concurrency = new AssessmentCriterion(
                "required-concurrency", "PRIVATE_CONCURRENCY_CRITERION", "data.redis.cache",
                QuestionPurpose.FILL_REQUIRED_GAP, SafeFocusDimension.CONCURRENCY_CONFLICT, null);
        QuestionAssessmentPlan plan = new QuestionAssessmentPlan(
                "plan-safe-focus", question().questionId(), AssessmentMode.FROZEN_PLAN,
                List.of("data.redis.cache"), List.of(recovery, concurrency), List.of(),
                QuestionBundleSource.MODEL_DRAFT_VALIDATED, QuestionOriginType.DYNAMIC_MODEL_DRAFT,
                "work-safe-focus", 1, 1, NOW);
        SafeFollowUpCueResolver resolver = new SafeFollowUpCueResolver();

        AnswerEvaluation recoveryEvaluation = partialEvaluation("missing-recovery", "required-recovery");
        AnswerEvaluation concurrencyEvaluation = partialEvaluation("missing-concurrency", "required-concurrency");
        FinalActionDecision recoveryDecision = fillDecision("missing-recovery");
        FinalActionDecision concurrencyDecision = fillDecision("missing-concurrency");
        SafeFollowUpCue recoveryCue = resolver.resolve(recoveryDecision, recoveryEvaluation, plan);
        SafeFollowUpCue concurrencyCue = resolver.resolve(concurrencyDecision, concurrencyEvaluation, plan);

        assertThat(recoveryCue.focusDimension()).isEqualTo(SafeFocusDimension.RECOVERY);
        assertThat(concurrencyCue.focusDimension()).isEqualTo(SafeFocusDimension.CONCURRENCY_CONFLICT);
        assertThat(recoveryCue).isNotEqualTo(concurrencyCue);
        assertThat(codec.write(List.of(recoveryCue, concurrencyCue)))
                .doesNotContain("PRIVATE_RECOVERY_CRITERION", "PRIVATE_CONCURRENCY_CRITERION",
                        "required-recovery", "required-concurrency", "missing-recovery", "missing-concurrency");

        StructuredPromptTemplates templates = new StructuredPromptTemplates();
        String recoveryPrompt = templates.question("op-recovery", List.of(),
                generatorInput(QuestionPurpose.FILL_REQUIRED_GAP, SafeFocusDimension.RECOVERY)).userPrompt();
        String concurrencyPrompt = templates.question("op-concurrency", List.of(),
                generatorInput(QuestionPurpose.FILL_REQUIRED_GAP,
                        SafeFocusDimension.CONCURRENCY_CONFLICT)).userPrompt();
        assertThat(questionInputJson(recoveryPrompt)).contains("\"safeFocusDimension\":\"RECOVERY\"")
                .doesNotContain("CONCURRENCY_CONFLICT");
        assertThat(questionInputJson(concurrencyPrompt)).contains("\"safeFocusDimension\":\"CONCURRENCY_CONFLICT\"")
                .doesNotContain("\"safeFocusDimension\":\"RECOVERY\"");
        assertThat(recoveryPrompt).isNotEqualTo(concurrencyPrompt);
        assertThat(countOccurrences(recoveryPrompt, "候选人已经看到的当前原题？")).isEqualTo(1);
        assertThat(countOccurrences(concurrencyPrompt, "候选人已经看到的当前原题？")).isEqualTo(1);

        FinalActionDecision clarify = new FinalActionDecision(
                DynamicAction.CLARIFY, DynamicAction.CLARIFY, List.of(DynamicAction.CLARIFY),
                com.interviewagent.audit.ReasonCode.BLOCKING_AMBIGUITY,
                Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE, false, false, null,
                List.of("CLARIFICATION_NEED:private-id"), "clarify");
        SafeFollowUpCue clarifyCue = resolver.resolve(clarify, recoveryEvaluation, plan);
        assertThat(clarifyCue.capabilityRef()).isNull();
        assertThat(clarifyCue.focusDimension()).isNull();
        String clarifyPrompt = templates.question("op-clarify", List.of(),
                generatorInput(QuestionPurpose.CLARIFY_MEANING, null)).userPrompt();
        assertThat(questionInputJson(clarifyPrompt)).contains("\"safeFocusDimension\":null")
                .doesNotContain("\"safeFocusDimension\":\"RECOVERY\"", "CONCURRENCY_CONFLICT",
                        "PRIVATE_RECOVERY_CRITERION", "PRIVATE_CONCURRENCY_CRITERION");
        assertThat(countOccurrences(clarifyPrompt, "候选人已经看到的当前原题？")).isEqualTo(1);
    }

    private QuestionContract.Input generatorInput(QuestionPurpose purpose, SafeFocusDimension dimension) {
        return new QuestionContract.Input(
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP, purpose,
                Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE,
                purpose == QuestionPurpose.CLARIFY_MEANING
                        ? ReasonCode.BLOCKING_AMBIGUITY : ReasonCode.REQUIRED_POINT_MISSING,
                false, false, dimension, "候选人已经看到的当前原题？", List.of(),
                new QuestionContract.OutputPolicy("ZH-CN", 300, true, List.of("正确答案")),
                DynamicAction.FOLLOW_UP);
    }

    private String questionInputJson(String prompt) {
        String startMarker = "QuestionGenerationInput JSON：\n";
        String endMarker = "\n\nQuestionGenerationInput v2 Schema：";
        int start = prompt.indexOf(startMarker) + startMarker.length();
        return prompt.substring(start, prompt.indexOf(endMarker, start));
    }

    private QuestionBundleDraft validDraft() {
        var required = new QuestionAssessmentPlanDraft.CriterionDraft(
                "Explain the cache failure path", "data.redis.cache",
                SafeFocusDimension.FAILURE_MODE);
        var optional = new QuestionAssessmentPlanDraft.CriterionDraft(
                "Discuss behavior under extreme concurrency", "data.redis.cache",
                SafeFocusDimension.CONCURRENCY_CONFLICT);
        return new QuestionBundleDraft(question(),
                new QuestionAssessmentPlanDraft(List.of(required), List.of(optional)));
    }

    private int countOccurrences(String value, String needle) {
        return (value.length() - value.replace(needle, "").length()) / needle.length();
    }

    private InterviewQuestion question() {
        return new InterviewQuestion("question-001", "如何处理缓存一致性？", QuestionKind.MAIN,
                QuestionTrigger.INTERVIEW_START, "topic-001", Difficulty.INTERMEDIATE,
                List.of("CAPABILITY:data.redis.cache"), List.of("CAPABILITY:data.redis.cache"));
    }

    private InterviewSession readySession() {
        List<PlannedTopic> topics = java.util.stream.IntStream.rangeClosed(1, 5)
                .mapToObj(index -> new PlannedTopic("topic-00" + index, index,
                        TopicSourceType.INDEPENDENT_FOUNDATION, "主题" + index, "目标" + index,
                        List.of("data.redis.cache"), Difficulty.INTERMEDIATE)).toList();
        return new InterviewEngine().createReady("session-001", "profile-001",
                new InterviewPlanDefinition("plan-001", 1, topics));
    }

    private DecisionContext decisionContext() {
        return new DecisionContext(Difficulty.INTERMEDIATE, 0, 1, 4,
                false, 0, "topic-002", Difficulty.INTERMEDIATE);
    }

    private AnswerEvaluation partialEvaluation(String requirementRef) {
        return partialEvaluation("missing-1", requirementRef);
    }

    private AnswerEvaluation partialEvaluation(String missingId, String requirementRef) {
        return new AnswerEvaluation(AnswerStatus.PARTIAL, Relevance.RELEVANT,
                Correctness.MOSTLY_CORRECT, Completeness.PARTIAL, AnswerDepth.SHALLOW,
                EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT, List.of(),
                List.of(new EvaluationMissingPoint(missingId, "失败路径", "data.redis.cache",
                        requirementRef)), List.of(), List.of(), AnswerInterpretability.CLEAR,
                DifficultyFit.AT_LEVEL, List.of());
    }

    private FinalActionDecision fillDecision(String missingId) {
        return new FinalActionDecision(
                DynamicAction.FOLLOW_UP, DynamicAction.FOLLOW_UP, List.of(DynamicAction.FOLLOW_UP),
                com.interviewagent.audit.ReasonCode.REQUIRED_POINT_MISSING,
                Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE, false, false, null,
                List.of("MISSING_POINT:" + missingId), "fill required gap");
    }
}


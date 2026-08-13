package com.interviewagent.application;

import com.interviewagent.domain.*;
import com.interviewagent.persistence.PersistenceJsonCodec;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Converts an untrusted draft into a backend-signed, immutable question bundle. */
public final class QuestionBundleIssuer {
    private final IdentifierGenerator identifiers;
    private final Clock clock;
    private final PersistenceJsonCodec codec;

    public QuestionBundleIssuer(IdentifierGenerator identifiers, Clock clock, PersistenceJsonCodec codec) {
        this.identifiers = identifiers;
        this.clock = clock;
        this.codec = codec;
    }

    public QuestionBundle issue(String sessionId,
                                String issuerWorkId,
                                QuestionBundleDraft draft,
                                List<String> allowedCapabilityIds,
                                QuestionBundleSource source,
                                QuestionOriginType originType,
                                String originRef,
                                int planVersion,
                                Set<String> existingFingerprints) {
        if (draft == null || draft.question() == null || draft.assessmentPlan() == null) {
            throw new DomainRuleViolation("question and assessment plan draft must be generated together");
        }
        if (blank(sessionId) || blank(issuerWorkId) || blank(originRef) || originType == null
                || planVersion < 1) {
            throw new DomainRuleViolation("question bundle issuance identity is incomplete");
        }
        InterviewQuestion question = draft.question();
        QuestionAssessmentPlanDraft planDraft = draft.assessmentPlan();
        Set<String> allowed = Set.copyOf(allowedCapabilityIds);
        if (allowed.isEmpty() || planDraft.requiredCriteria().isEmpty()) {
            throw new DomainRuleViolation("planned question requires capabilities and required criteria");
        }
        if (planDraft.requiredCriteria().size() > 12 || planDraft.optionalDepthPoints().size() > 12) {
            throw new DomainRuleViolation("assessment plan exceeds criterion limits");
        }
        String fingerprint = questionFingerprint(question.questionText());
        if (existingFingerprints.contains(fingerprint)) {
            throw new DomainRuleViolation("question fingerprint already exists");
        }
        validateQuestionCapabilityRefs(question, allowed);
        List<AssessmentCriterion> required = issueCriteria(planDraft.requiredCriteria(), allowed, true);
        List<AssessmentCriterion> optional = issueCriteria(planDraft.optionalDepthPoints(), allowed, false);
        Instant frozenAt = clock.instant();
        String assessmentPlanId = identifiers.nextId("assessment-plan");
        QuestionAssessmentPlan plan = new QuestionAssessmentPlan(assessmentPlanId, question.questionId(),
                AssessmentMode.FROZEN_PLAN, List.copyOf(allowed), required, optional, source,
                originType, originRef, 1, planVersion, frozenAt);
        String bundleId = identifiers.nextId("question-bundle");
        IntegrityPayload payload = new IntegrityPayload(bundleId, sessionId, issuerWorkId, question, plan, source,
                frozenAt, fingerprint);
        return new QuestionBundle(bundleId, sessionId, issuerWorkId, question, plan, source, frozenAt, fingerprint,
                codec.fingerprint(payload));
    }

    public void verify(QuestionBundle bundle) {
        verify(bundle, codec);
    }

    public static void verify(QuestionBundle bundle, PersistenceJsonCodec codec) {
        if (bundle == null || bundle.question() == null || bundle.assessmentPlan() == null
                || bundle.assessmentPlan().assessmentMode() != AssessmentMode.FROZEN_PLAN
                || blankStatic(bundle.issuerWorkId())
                || bundle.assessmentPlan().originType() == null
                || blankStatic(bundle.assessmentPlan().originRef())
                || bundle.assessmentPlan().assessmentPolicyVersion() != 1
                || bundle.assessmentPlan().planVersion() < 1
                || !bundle.question().questionId().equals(bundle.assessmentPlan().questionId())
                || !bundle.frozenAt().equals(bundle.assessmentPlan().frozenAt())
                || !bundle.questionFingerprint().equals(questionFingerprint(bundle.question().questionText()))) {
            throw new DomainRuleViolation("question bundle structural integrity failed");
        }
        validateFrozenCriteria(bundle.assessmentPlan());
        IntegrityPayload payload = new IntegrityPayload(bundle.bundleId(), bundle.sessionId(), bundle.issuerWorkId(),
                bundle.question(),
                bundle.assessmentPlan(), bundle.source(), bundle.frozenAt(), bundle.questionFingerprint());
        if (!bundle.canonicalSha256().equals(codec.fingerprint(payload))) {
            throw new DomainRuleViolation("question bundle canonical hash mismatch");
        }
    }

    public static String questionFingerprint(String questionText) {
        String normalized = questionText == null ? ""
                : questionText.toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{S}\\s]+", "");
        return new PersistenceJsonCodec().hash(normalized);
    }

    private static void validateFrozenCriteria(QuestionAssessmentPlan plan) {
        Set<String> allowed = Set.copyOf(plan.capabilityIds());
        List<AssessmentCriterion> all = new ArrayList<>(plan.requiredCriteria());
        all.addAll(plan.optionalDepthPoints());
        boolean hasLegacyLabels = all.stream().anyMatch(item -> !blankStatic(item.capabilityLabel()));
        boolean hasNewNullLabels = all.stream().anyMatch(item -> blankStatic(item.capabilityLabel()));
        if (hasLegacyLabels && hasNewNullLabels) {
            throw new DomainRuleViolation("frozen assessment plan mixes legacy and current criterion formats");
        }
        Set<String> legacyKeys = new HashSet<>();
        Set<SafeFocusDimension> currentDimensions = new HashSet<>();
        if (plan.requiredCriteria().isEmpty()) {
            throw new DomainRuleViolation("frozen assessment plan has no required criteria");
        }
        for (AssessmentCriterion criterion : plan.requiredCriteria()) {
            validateFrozenCriterion(criterion, allowed, QuestionPurpose.FILL_REQUIRED_GAP);
            boolean added = hasLegacyLabels
                    ? legacyKeys.add(criterion.capabilityRef() + ":" + criterion.focusDimension())
                    : currentDimensions.add(criterion.focusDimension());
            if (!added) {
                throw new DomainRuleViolation(hasLegacyLabels
                        ? "legacy frozen criteria duplicate capability and focus dimension"
                        : "frozen required criteria duplicate a global focus dimension");
            }
        }
        for (AssessmentCriterion criterion : plan.optionalDepthPoints()) {
            validateFrozenCriterion(criterion, allowed, QuestionPurpose.ADD_CONSTRAINT);
        }
    }

    private static void validateFrozenCriterion(AssessmentCriterion criterion, Set<String> allowed,
                                                QuestionPurpose purpose) {
        if (criterion == null || blankStatic(criterion.criterionId()) || blankStatic(criterion.description())
                || blankStatic(criterion.capabilityRef()) || !allowed.contains(criterion.capabilityRef())
                || criterion.cuePurpose() != purpose || criterion.focusDimension() == null) {
            throw new DomainRuleViolation("frozen assessment criterion is incomplete or inconsistent");
        }
    }

    private List<AssessmentCriterion> issueCriteria(List<QuestionAssessmentPlanDraft.CriterionDraft> drafts,
                                                    Set<String> allowed, boolean required) {
        List<AssessmentCriterion> result = new ArrayList<>();
        Set<String> normalizedDescriptions = new HashSet<>();
        Set<SafeFocusDimension> requiredDimensions = new HashSet<>();
        if (required && drafts.size() > SafeFocusDimension.values().length) {
            throw new DomainRuleViolation("required criteria exceed safe focus dimension capacity");
        }
        for (QuestionAssessmentPlanDraft.CriterionDraft draft : drafts) {
            if (draft == null || blank(draft.description()) || blank(draft.capabilityRef())
                    || draft.focusDimension() == null) {
                throw new DomainRuleViolation("assessment criterion draft is incomplete");
            }
            if (!allowed.contains(draft.capabilityRef())) {
                throw new DomainRuleViolation("assessment criterion crosses topic capability scope");
            }
            String normalized = draft.description().strip().toLowerCase(Locale.ROOT);
            if (!normalizedDescriptions.add(normalized)) {
                throw new DomainRuleViolation("duplicate assessment criterion");
            }
            if (draft.description().length() > 240) {
                throw new DomainRuleViolation("assessment criterion text exceeds limit");
            }
            if (required && !requiredDimensions.add(draft.focusDimension())) {
                throw new DomainRuleViolation("required criteria must use globally unique focus dimensions");
            }
            result.add(new AssessmentCriterion(identifiers.nextId(required ? "required" : "optional"),
                    draft.description().strip(), draft.capabilityRef(),
                    required ? QuestionPurpose.FILL_REQUIRED_GAP : QuestionPurpose.ADD_CONSTRAINT,
                    draft.focusDimension(), null));
        }
        return List.copyOf(result);
    }

    private void validateQuestionCapabilityRefs(InterviewQuestion question, Set<String> allowed) {
        for (String ref : question.sourceRefs()) {
            if (ref.startsWith("CAPABILITY:") && !allowed.contains(ref.substring("CAPABILITY:".length()))) {
                throw new DomainRuleViolation("question source crosses topic capability scope");
            }
        }
    }

    private boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean blankStatic(String value) {
        return value == null || value.isBlank();
    }

    private record IntegrityPayload(String bundleId, String sessionId, String issuerWorkId,
                                    InterviewQuestion question,
                                    QuestionAssessmentPlan assessmentPlan, QuestionBundleSource source,
                                    Instant frozenAt, String questionFingerprint) {
    }
}


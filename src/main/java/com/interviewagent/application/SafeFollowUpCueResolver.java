package com.interviewagent.application;

import com.interviewagent.domain.*;

/** Selects private capability ownership and one safe enum; no private text is projected to the generator. */
public final class SafeFollowUpCueResolver {
    public SafeFollowUpCue resolve(FinalActionDecision decision,
                                   AnswerEvaluation evaluation,
                                   QuestionAssessmentPlan plan) {
        QuestionPurpose purpose = decision.questionPurpose();
        if (purpose == QuestionPurpose.FILL_REQUIRED_GAP) {
            AssessmentCriterion criterion = requiredCriterion(decision, evaluation, plan);
            return new SafeFollowUpCue(purpose, criterion.capabilityRef(), criterion.focusDimension());
        }
        if (purpose == QuestionPurpose.ADD_CONSTRAINT) {
            AssessmentCriterion criterion = plan.optionalDepthPoints().stream().findFirst()
                    .orElseGet(() -> plan.requiredCriteria().stream().findFirst()
                            .orElseThrow(() -> new DomainRuleViolation("constraint follow-up has no capability")));
            SafeFocusDimension dimension = criterion.cuePurpose() == QuestionPurpose.ADD_CONSTRAINT
                    ? criterion.focusDimension() : SafeFocusDimension.TRADE_OFF;
            return new SafeFollowUpCue(purpose, criterion.capabilityRef(), dimension);
        }
        if (purpose == QuestionPurpose.CHECK_PREREQUISITE) {
            AssessmentCriterion criterion = plan.requiredCriteria().stream().findFirst()
                    .orElseThrow(() -> new DomainRuleViolation("prerequisite follow-up has no capability"));
            return new SafeFollowUpCue(purpose, criterion.capabilityRef(), SafeFocusDimension.DEFINITION);
        }
        return new SafeFollowUpCue(purpose, null, null);
    }

    private AssessmentCriterion requiredCriterion(FinalActionDecision decision,
                                                   AnswerEvaluation evaluation,
                                                   QuestionAssessmentPlan plan) {
        if (plan.assessmentMode() != AssessmentMode.FROZEN_PLAN) {
            throw new DomainRuleViolation("legacy unplanned question cannot fill a required gap");
        }
        String missingRef = decision.targetFocusRefs().stream()
                .filter(ref -> ref.startsWith("MISSING_POINT:"))
                .findFirst().orElseThrow(() -> new DomainRuleViolation("fill decision has no missing point ref"));
        String missingId = missingRef.substring("MISSING_POINT:".length());
        EvaluationMissingPoint missing = evaluation.missingRequiredPoints().stream()
                .filter(point -> point.missingPointId().equals(missingId)).findFirst()
                .orElseThrow(() -> new DomainRuleViolation("fill decision has a dangling missing point ref"));
        AssessmentCriterion criterion = plan.requiredCriteria().stream()
                .filter(item -> item.criterionId().equals(missing.requirementRef())).findFirst()
                .orElseThrow(() -> new DomainRuleViolation("missing requirement ref is not a frozen required criterion"));
        if (criterion.cuePurpose() != QuestionPurpose.FILL_REQUIRED_GAP) {
            throw new DomainRuleViolation("required criterion cue purpose mismatch");
        }
        return criterion;
    }
}

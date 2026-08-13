package com.interviewagent.domain;

import com.interviewagent.audit.ReasonCode;

import java.util.List;

public record FinalActionDecision(
        DynamicAction suggestedAction,
        DynamicAction finalAction,
        List<DynamicAction> allowedActionsAtDecision,
        ReasonCode overrideReasonCode,
        Difficulty difficultyBefore,
        Difficulty difficultyAfter,
        boolean closeCurrentTopic,
        boolean endInterview,
        String nextTopicId,
        List<String> targetFocusRefs,
        String shortDecisionBasis,
        TopicDirective topicDirective,
        DifficultyDirective difficultyDirective,
        QuestionPurpose questionPurpose,
        DynamicAction legacyAction,
        LegacyActionSource legacyActionSource
) {
    public FinalActionDecision {
        allowedActionsAtDecision = allowedActionsAtDecision == null
                ? List.of()
                : List.copyOf(allowedActionsAtDecision);
        targetFocusRefs = targetFocusRefs == null ? List.of() : List.copyOf(targetFocusRefs);
        legacyAction = legacyAction == null ? finalAction : legacyAction;
        legacyActionSource = legacyActionSource == null
                ? LegacyActionSource.LEGACY_MODEL_PIPELINE
                : legacyActionSource;
        topicDirective = topicDirective == null
                ? legacyTopicDirective(finalAction, endInterview)
                : topicDirective;
        difficultyDirective = difficultyDirective == null
                ? legacyDifficultyDirective(finalAction, endInterview)
                : difficultyDirective;
        questionPurpose = questionPurpose == null
                ? legacyQuestionPurpose(finalAction, endInterview)
                : questionPurpose;
        if (legacyActionSource == LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY) {
            DynamicAction mapped = new LegacyActionMapper().map(
                    topicDirective, difficultyDirective, questionPurpose);
            if (legacyAction != mapped || suggestedAction != mapped || finalAction != mapped) {
                throw new DomainRuleViolation("system-derived legacy action is inconsistent with turn decision");
            }
        }
    }

    public FinalActionDecision(
            DynamicAction suggestedAction,
            DynamicAction finalAction,
            List<DynamicAction> allowedActionsAtDecision,
            ReasonCode overrideReasonCode,
            Difficulty difficultyBefore,
            Difficulty difficultyAfter,
            boolean closeCurrentTopic,
            boolean endInterview,
            String nextTopicId,
            List<String> targetFocusRefs,
            String shortDecisionBasis
    ) {
        this(suggestedAction, finalAction, allowedActionsAtDecision, overrideReasonCode,
                difficultyBefore, difficultyAfter, closeCurrentTopic, endInterview, nextTopicId,
                targetFocusRefs, shortDecisionBasis, null, null, null, null, null);
    }

    public ReasonCode reasonCode() {
        return overrideReasonCode;
    }

    public List<String> focusRefs() {
        return targetFocusRefs;
    }

    private static TopicDirective legacyTopicDirective(DynamicAction action, boolean endInterview) {
        if (endInterview) {
            return TopicDirective.END_INTERVIEW;
        }
        return action == DynamicAction.SWITCH_TOPIC
                ? TopicDirective.SWITCH_TOPIC
                : TopicDirective.CONTINUE_CURRENT;
    }

    private static DifficultyDirective legacyDifficultyDirective(DynamicAction action, boolean endInterview) {
        if (endInterview) {
            return DifficultyDirective.NONE;
        }
        return switch (action) {
            case DEEPEN -> DifficultyDirective.RAISE;
            case SIMPLIFY -> DifficultyDirective.LOWER;
            case SWITCH_TOPIC -> DifficultyDirective.FROM_NEXT_TOPIC_PLAN;
            default -> DifficultyDirective.KEEP;
        };
    }

    private static QuestionPurpose legacyQuestionPurpose(DynamicAction action, boolean endInterview) {
        if (endInterview || action == DynamicAction.SWITCH_TOPIC) {
            return QuestionPurpose.NONE;
        }
        return switch (action) {
            case CLARIFY -> QuestionPurpose.CLARIFY_MEANING;
            case FOLLOW_UP -> QuestionPurpose.FILL_REQUIRED_GAP;
            case DEEPEN -> QuestionPurpose.ADD_CONSTRAINT;
            case SIMPLIFY -> QuestionPurpose.CHECK_PREREQUISITE;
            case SWITCH_TOPIC -> QuestionPurpose.NONE;
        };
    }
}

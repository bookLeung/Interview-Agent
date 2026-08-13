package com.interviewagent.domain;

import java.util.List;

public record ActionSuggestion(
        DynamicAction suggestedAction,
        List<String> targetFocusRefs,
        String shortRationale,
        Difficulty suggestedDifficulty,
        LegacyActionSource source
) {
    public ActionSuggestion {
        targetFocusRefs = targetFocusRefs == null ? List.of() : List.copyOf(targetFocusRefs);
        source = source == null ? LegacyActionSource.LEGACY_MODEL_PIPELINE : source;
    }

    public ActionSuggestion(DynamicAction suggestedAction, List<String> targetFocusRefs,
                            String shortRationale, Difficulty suggestedDifficulty) {
        this(suggestedAction, targetFocusRefs, shortRationale, suggestedDifficulty,
                LegacyActionSource.LEGACY_MODEL_PIPELINE);
    }

    public static ActionSuggestion systemDerived(FinalActionDecision decision) {
        return new ActionSuggestion(
                decision.legacyAction(),
                decision.focusRefs(),
                decision.shortDecisionBasis(),
                decision.topicDirective() == TopicDirective.END_INTERVIEW
                        || decision.topicDirective() == TopicDirective.SWITCH_TOPIC
                        ? null : decision.difficultyAfter(),
                LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY
        );
    }

    public static ActionSuggestion skipped() {
        return new ActionSuggestion(DynamicAction.SWITCH_TOPIC, List.of(),
                "candidate skipped current question", null, LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
    }
}

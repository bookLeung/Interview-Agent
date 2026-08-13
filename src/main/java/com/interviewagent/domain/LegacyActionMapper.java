package com.interviewagent.domain;

public final class LegacyActionMapper {
    public DynamicAction map(TopicDirective topicDirective, DifficultyDirective difficultyDirective,
                             QuestionPurpose questionPurpose) {
        if (topicDirective == TopicDirective.END_INTERVIEW
                && difficultyDirective == DifficultyDirective.NONE
                && questionPurpose == QuestionPurpose.NONE) {
            return DynamicAction.SWITCH_TOPIC;
        }
        if (topicDirective == TopicDirective.SWITCH_TOPIC
                && difficultyDirective == DifficultyDirective.FROM_NEXT_TOPIC_PLAN
                && questionPurpose == QuestionPurpose.NONE) {
            return DynamicAction.SWITCH_TOPIC;
        }
        if (topicDirective != TopicDirective.CONTINUE_CURRENT) {
            throw new DomainRuleViolation("invalid legacy action compatibility combination");
        }
        return switch (questionPurpose) {
            case CLARIFY_MEANING, REFOCUS_TOPIC -> requireDifficulty(
                    difficultyDirective, DifficultyDirective.KEEP, DynamicAction.CLARIFY);
            case FILL_REQUIRED_GAP -> requireDifficulty(
                    difficultyDirective, DifficultyDirective.KEEP, DynamicAction.FOLLOW_UP);
            case ADD_CONSTRAINT -> requireDifficulty(
                    difficultyDirective, DifficultyDirective.RAISE, DynamicAction.DEEPEN);
            case CHECK_PREREQUISITE -> requireDifficulty(
                    difficultyDirective, DifficultyDirective.LOWER, DynamicAction.SIMPLIFY);
            case NONE -> throw new DomainRuleViolation("continuing a topic requires a question purpose");
        };
    }

    private DynamicAction requireDifficulty(DifficultyDirective actual, DifficultyDirective expected,
                                            DynamicAction action) {
        if (actual != expected) {
            throw new DomainRuleViolation("question purpose and difficulty directive are inconsistent");
        }
        return action;
    }
}

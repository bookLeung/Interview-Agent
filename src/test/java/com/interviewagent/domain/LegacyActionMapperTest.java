package com.interviewagent.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegacyActionMapperTest {
    private final LegacyActionMapper mapper = new LegacyActionMapper();

    @Test
    void mapsEveryApprovedCompatibilityCombination() {
        assertThat(mapper.map(TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.CLARIFY_MEANING)).isEqualTo(DynamicAction.CLARIFY);
        assertThat(mapper.map(TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.REFOCUS_TOPIC)).isEqualTo(DynamicAction.CLARIFY);
        assertThat(mapper.map(TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP)).isEqualTo(DynamicAction.FOLLOW_UP);
        assertThat(mapper.map(TopicDirective.CONTINUE_CURRENT, DifficultyDirective.RAISE,
                QuestionPurpose.ADD_CONSTRAINT)).isEqualTo(DynamicAction.DEEPEN);
        assertThat(mapper.map(TopicDirective.CONTINUE_CURRENT, DifficultyDirective.LOWER,
                QuestionPurpose.CHECK_PREREQUISITE)).isEqualTo(DynamicAction.SIMPLIFY);
        assertThat(mapper.map(TopicDirective.SWITCH_TOPIC, DifficultyDirective.FROM_NEXT_TOPIC_PLAN,
                QuestionPurpose.NONE)).isEqualTo(DynamicAction.SWITCH_TOPIC);
        assertThat(mapper.map(TopicDirective.END_INTERVIEW, DifficultyDirective.NONE,
                QuestionPurpose.NONE)).isEqualTo(DynamicAction.SWITCH_TOPIC);
    }

    @Test
    void rejectsCrossDimensionContradictions() {
        assertThatThrownBy(() -> mapper.map(
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.LOWER,
                QuestionPurpose.FILL_REQUIRED_GAP))
                .isInstanceOf(DomainRuleViolation.class);
        assertThatThrownBy(() -> mapper.map(
                TopicDirective.SWITCH_TOPIC, DifficultyDirective.KEEP,
                QuestionPurpose.NONE))
                .isInstanceOf(DomainRuleViolation.class);
    }
}

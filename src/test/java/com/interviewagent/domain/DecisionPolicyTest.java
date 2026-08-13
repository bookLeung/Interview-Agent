package com.interviewagent.domain;

import com.interviewagent.audit.ReasonCode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DecisionPolicyTest {
    private final DecisionPolicy policy = new DecisionPolicy();
    private final DecisionContext normal = new DecisionContext(
            Difficulty.INTERMEDIATE, 0, 1, 4, false, 0,
            "topic-002", Difficulty.INTERMEDIATE);

    @Test
    void blockingAmbiguityAsksForMeaningBeforeFillingKnownGaps() {
        AnswerEvaluation ambiguousWithGap = new AnswerEvaluation(
                AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.MOSTLY_CORRECT,
                Completeness.PARTIAL, AnswerDepth.SHALLOW, EvaluationConfidence.HIGH,
                CoverageAssessment.INSUFFICIENT, List.of(),
                List.of(new EvaluationMissingPoint("missing-001", "必要点", "java.language", "required-001")),
                List.of(), List.of("clarify-001"), AnswerInterpretability.AMBIGUOUS,
                DifficultyFit.AT_LEVEL,
                List.of(new EvaluationClarificationNeed("clarify-001", "evidence-001",
                        "指代对象不唯一", ClarificationJudgmentImpact.BLOCKS_EVALUATION)));

        FinalActionDecision decision = policy.decide(normal, ambiguousWithGap);

        assertDecision(decision, TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.CLARIFY_MEANING, DynamicAction.CLARIFY);
        assertThat(decision.focusRefs()).containsExactly("CLARIFICATION_NEED:clarify-001");
        assertThat(decision.reasonCode()).isEqualTo(ReasonCode.BLOCKING_AMBIGUITY);
    }

    @Test
    void nonBlockingWordingDoesNotStealRequiredGapFollowUp() {
        AnswerEvaluation evaluation = new AnswerEvaluation(
                AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.MOSTLY_CORRECT,
                Completeness.PARTIAL, AnswerDepth.SHALLOW, EvaluationConfidence.HIGH,
                CoverageAssessment.INSUFFICIENT, List.of(),
                List.of(new EvaluationMissingPoint("missing-001", "必要点", "java.language", "required-001")),
                List.of(), List.of("clarify-001"), AnswerInterpretability.AMBIGUOUS,
                DifficultyFit.AT_LEVEL,
                List.of(new EvaluationClarificationNeed("clarify-001", "evidence-001",
                        "措辞略泛但不影响判断", ClarificationJudgmentImpact.NON_BLOCKING)));

        FinalActionDecision decision = policy.decide(normal, evaluation);

        assertDecision(decision, TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP, DynamicAction.FOLLOW_UP);
        assertThat(decision.focusRefs()).containsExactly("MISSING_POINT:missing-001");
    }

    @Test
    void completeAnswerAddsConstraintWhileTopicCoverageIsInsufficient() {
        FinalActionDecision decision = policy.decide(normal, InterviewTestData.completeNeedsMoreCoverage());

        assertDecision(decision, TopicDirective.CONTINUE_CURRENT, DifficultyDirective.RAISE,
                QuestionPurpose.ADD_CONSTRAINT, DynamicAction.DEEPEN);
        assertThat(decision.difficultyAfter()).isEqualTo(Difficulty.ADVANCED);
    }

    @Test
    void prerequisiteSignalLowersDifficultyExactlyOnce() {
        FinalActionDecision decision = policy.decide(normal, InterviewTestData.incorrect());

        assertDecision(decision, TopicDirective.CONTINUE_CURRENT, DifficultyDirective.LOWER,
                QuestionPurpose.CHECK_PREREQUISITE, DynamicAction.SIMPLIFY);
        assertThat(decision.difficultyAfter()).isEqualTo(Difficulty.BASIC);
    }

    @Test
    void firstClearOffTopicAnswerRefocusesWithoutPretendingItIsAmbiguous() {
        FinalActionDecision decision = policy.decide(normal, InterviewTestData.offTopic());

        assertDecision(decision, TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.REFOCUS_TOPIC, DynamicAction.CLARIFY);
        assertThat(decision.reasonCode()).isEqualTo(ReasonCode.FIRST_OFF_TOPIC_REFOCUS);
    }

    @Test
    void sufficientCoverageSwitchesAndLastTopicEnds() {
        FinalActionDecision switched = policy.decide(normal, InterviewTestData.complete());
        DecisionContext last = new DecisionContext(
                Difficulty.ADVANCED, 0, 7, 0, false, 0, null, null);
        FinalActionDecision ended = policy.decide(last, InterviewTestData.complete());

        assertDecision(switched, TopicDirective.SWITCH_TOPIC, DifficultyDirective.FROM_NEXT_TOPIC_PLAN,
                QuestionPurpose.NONE, DynamicAction.SWITCH_TOPIC);
        assertThat(switched.nextTopicId()).isEqualTo("topic-002");
        assertDecision(ended, TopicDirective.END_INTERVIEW, DifficultyDirective.NONE,
                QuestionPurpose.NONE, DynamicAction.SWITCH_TOPIC);
        assertThat(ended.endInterview()).isTrue();
    }

    @Test
    void doNotKnowCanCheckPrerequisiteOnceThenMustSwitch() {
        FinalActionDecision first = policy.decide(normal, InterviewTestData.doNotKnow());
        DecisionContext simplified = new DecisionContext(
                Difficulty.BASIC, 1, 2, 4, true, 0,
                "topic-002", Difficulty.INTERMEDIATE);
        FinalActionDecision second = policy.decide(simplified, InterviewTestData.doNotKnow());

        assertDecision(first, TopicDirective.CONTINUE_CURRENT, DifficultyDirective.LOWER,
                QuestionPurpose.CHECK_PREREQUISITE, DynamicAction.SIMPLIFY);
        assertDecision(second, TopicDirective.SWITCH_TOPIC, DifficultyDirective.FROM_NEXT_TOPIC_PLAN,
                QuestionPurpose.NONE, DynamicAction.SWITCH_TOPIC);
        assertThat(second.reasonCode()).isEqualTo(ReasonCode.DO_NOT_KNOW_AFTER_SIMPLIFY);
    }

    @Test
    void repeatedOffTopicAndUnexplainedLowConfidenceSwitchSafely() {
        DecisionContext repeated = new DecisionContext(
                Difficulty.INTERMEDIATE, 1, 2, 4, false, 1,
                "topic-002", Difficulty.INTERMEDIATE);

        FinalActionDecision offTopic = policy.decide(repeated, InterviewTestData.offTopic());
        FinalActionDecision lowConfidence = policy.decide(normal, InterviewTestData.lowConfidence());

        assertThat(offTopic.topicDirective()).isEqualTo(TopicDirective.SWITCH_TOPIC);
        assertThat(offTopic.reasonCode()).isEqualTo(ReasonCode.REPEATED_OFF_TOPIC);
        assertThat(lowConfidence.topicDirective()).isEqualTo(TopicDirective.SWITCH_TOPIC);
        assertThat(lowConfidence.reasonCode()).isEqualTo(ReasonCode.LOW_CONFIDENCE_PROTECTION);
    }

    @Test
    void hardLimitsWinBeforeAnswerSemantics() {
        DecisionContext followUpLimit = new DecisionContext(
                Difficulty.ADVANCED, 2, 3, 4, false, 0,
                "topic-002", Difficulty.INTERMEDIATE);
        DecisionContext globalLimit = new DecisionContext(
                Difficulty.BASIC, 0, 12, 0, false, 0,
                null, null);
        DecisionContext reservedBudget = new DecisionContext(
                Difficulty.INTERMEDIATE, 1, 10, 2, false, 0,
                "topic-004", Difficulty.BASIC);

        assertThat(policy.decide(followUpLimit, InterviewTestData.ambiguous()).reasonCode())
                .isEqualTo(ReasonCode.TOPIC_FOLLOW_UP_LIMIT_REACHED);
        assertThat(policy.decide(globalLimit, InterviewTestData.partial()).topicDirective())
                .isEqualTo(TopicDirective.END_INTERVIEW);
        assertThat(policy.decide(reservedBudget, InterviewTestData.completeNeedsMoreCoverage()).reasonCode())
                .isEqualTo(ReasonCode.QUESTION_BUDGET_RESERVED);
    }

    @Test
    void advancedConstraintKeepsResolvedDifficultyButRetainsRaiseIntent() {
        DecisionContext advanced = new DecisionContext(
                Difficulty.ADVANCED, 0, 1, 4, false, 0,
                "topic-002", Difficulty.INTERMEDIATE);

        FinalActionDecision decision = policy.decide(
                advanced, InterviewTestData.completeNeedsMoreCoverage());

        assertThat(decision.difficultyDirective()).isEqualTo(DifficultyDirective.RAISE);
        assertThat(decision.difficultyAfter()).isEqualTo(Difficulty.ADVANCED);
        assertThat(decision.questionPurpose()).isEqualTo(QuestionPurpose.ADD_CONSTRAINT);
    }

    @Test
    void legacySuggestionCannotInfluenceTheDecision() {
        FinalActionDecision decision = policy.decide(normal, InterviewTestData.partial(),
                InterviewTestData.suggestion(DynamicAction.SWITCH_TOPIC));

        assertDecision(decision, TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP, DynamicAction.FOLLOW_UP);
        assertThat(decision.legacyActionSource()).isEqualTo(LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
        assertThat(decision.suggestedAction()).isEqualTo(decision.finalAction());
    }

    private void assertDecision(FinalActionDecision decision,
                                TopicDirective topicDirective,
                                DifficultyDirective difficultyDirective,
                                QuestionPurpose purpose,
                                DynamicAction legacyAction) {
        assertThat(decision.topicDirective()).isEqualTo(topicDirective);
        assertThat(decision.difficultyDirective()).isEqualTo(difficultyDirective);
        assertThat(decision.questionPurpose()).isEqualTo(purpose);
        assertThat(decision.legacyAction()).isEqualTo(legacyAction);
        assertThat(decision.legacyActionSource()).isEqualTo(LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
        assertThat(decision.allowedActionsAtDecision()).containsExactly(legacyAction);
    }
}

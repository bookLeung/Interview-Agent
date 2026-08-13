package com.interviewagent.persistence;

import com.interviewagent.application.InterviewCommandType;
import com.interviewagent.domain.*;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PersistenceJsonCompatibilityTest {
    private final PersistenceJsonCodec codec = new PersistenceJsonCodec();

    @Test
    void readsLegacyEvaluationSuggestionAndDecisionJsonWithoutNewFields() {
        AnswerEvaluation evaluation = codec.read("""
                {"answerStatus":"PARTIAL","relevance":"RELEVANT","correctness":"MOSTLY_CORRECT",
                 "completeness":"PARTIAL","depth":"SHALLOW","confidence":"HIGH",
                 "coverageAssessment":"INSUFFICIENT","evidence":[],"missingPoints":[],
                 "contradictionIds":[],"clarificationNeedIds":["clarify-001"]}
                """, AnswerEvaluation.class);
        ActionSuggestion suggestion = codec.read("""
                {"suggestedAction":"CLARIFY","targetFocusRefs":[],"shortRationale":"legacy",
                 "suggestedDifficulty":"INTERMEDIATE"}
                """, ActionSuggestion.class);
        FinalActionDecision decision = codec.read("""
                {"suggestedAction":"CLARIFY","finalAction":"CLARIFY",
                 "allowedActionsAtDecision":["CLARIFY","SWITCH_TOPIC"],"overrideReasonCode":"NONE",
                 "difficultyBefore":"INTERMEDIATE","difficultyAfter":"INTERMEDIATE",
                 "closeCurrentTopic":false,"endInterview":false,"nextTopicId":null,
                 "targetFocusRefs":[],"shortDecisionBasis":"legacy"}
                """, FinalActionDecision.class);

        assertThat(evaluation.interpretability()).isEqualTo(AnswerInterpretability.AMBIGUOUS);
        assertThat(evaluation.hasBlockingClarificationNeed()).isTrue();
        assertThat(suggestion.source()).isEqualTo(LegacyActionSource.LEGACY_MODEL_PIPELINE);
        assertThat(decision.topicDirective()).isEqualTo(TopicDirective.CONTINUE_CURRENT);
        assertThat(decision.questionPurpose()).isEqualTo(QuestionPurpose.CLARIFY_MEANING);
        assertThat(decision.legacyActionSource()).isEqualTo(LegacyActionSource.LEGACY_MODEL_PIPELINE);
    }

    @Test
    void roundTripsSystemDerivedRefocusWithoutLosingOrthogonalMeaning() {
        FinalActionDecision decision = new FinalActionDecision(
                DynamicAction.CLARIFY, DynamicAction.CLARIFY, List.of(DynamicAction.CLARIFY),
                com.interviewagent.audit.ReasonCode.FIRST_OFF_TOPIC_REFOCUS,
                Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE,
                false, false, null, List.of(), "refocus",
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.REFOCUS_TOPIC, DynamicAction.CLARIFY,
                LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);

        FinalActionDecision restored = codec.read(codec.write(decision), FinalActionDecision.class);

        assertThat(restored.questionPurpose()).isEqualTo(QuestionPurpose.REFOCUS_TOPIC);
        assertThat(restored.legacyAction()).isEqualTo(DynamicAction.CLARIFY);
        assertThat(restored.legacyActionSource())
                .isEqualTo(LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
    }

    @SuppressWarnings("deprecation")
    @Test
    void legacyEvaluatedOverloadDiscardsTheModelSuggestion() {
        Instant now = Instant.parse("2026-07-30T00:00:00Z");
        TurnWork accepted = new TurnWork(
                "work-001", "session-001", "question-001", 3,
                InterviewCommandType.SUBMIT_ANSWER, TurnWorkStatus.ACCEPTED,
                InterviewAnswer.text("answer-001", "question-001", "回答"),
                null, null, null, null, null, null, null, null, 0,
                0, 0, 0, null, now, now);
        AnswerEvaluation evaluation = new AnswerEvaluation(
                AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.MOSTLY_CORRECT,
                Completeness.PARTIAL, AnswerDepth.SHALLOW, EvaluationConfidence.HIGH,
                CoverageAssessment.INSUFFICIENT, List.of(), List.of(), List.of(), List.of());
        ActionSuggestion legacyModelSuggestion = new ActionSuggestion(
                DynamicAction.SWITCH_TOPIC, List.of(), "model chose a legacy action", null);

        TurnWork checkpoint = accepted.evaluated(evaluation, legacyModelSuggestion, now);

        assertThat(checkpoint.status()).isEqualTo(TurnWorkStatus.EVALUATED);
        assertThat(checkpoint.evaluation()).isSameAs(evaluation);
        assertThat(checkpoint.suggestion()).isNull();
        assertThat(checkpoint.decision()).isNull();
    }
}

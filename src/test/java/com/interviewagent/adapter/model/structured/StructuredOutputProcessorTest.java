package com.interviewagent.adapter.model.structured;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.interviewagent.audit.ReasonCode;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v2.QuestionContract;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StructuredOutputProcessorTest {
    private static final List<ContractRef> EVALUATION_REFS = List.of(
            ref(ContractRef.RefType.TOPIC, "topic-001"),
            ref(ContractRef.RefType.QUESTION, "question-001"),
            ref(ContractRef.RefType.ANSWER, "answer-001")
    );
    private static final List<ContractRef> QUESTION_REFS = List.of(
            ref(ContractRef.RefType.TOPIC, "topic-001"),
            ref(ContractRef.RefType.MISSING_POINT, "missing-001")
    );

    private final StructuredOutputProcessor processor = new StructuredOutputProcessor();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validatesV2EvaluationFactsWithoutAnyModelActionAndMapsToDomain() {
        var validated = processor.processEvaluation(validEvaluationJson(), evaluationContext());

        assertThat(validated.evaluation().evidence()).extracting(EvaluationEvidence::quote)
                .containsExactly("先更新数据库");
        assertThat(validated.evaluation().missingRequiredPoints())
                .extracting(EvaluationMissingPoint::requirementRef)
                .containsExactly("required-001");
        assertThat(validated.evaluation().interpretability()).isEqualTo(AnswerInterpretability.CLEAR);
        assertThat(validated.evaluation().difficultyFit()).isEqualTo(DifficultyFit.AT_LEVEL);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-json",
            "[]",
            "{\"contractVersion\":\"2.0\"} {\"unexpected\":true}"
    })
    void rejectsMalformedNonObjectAndMultipleJsonValues(String response) {
        assertThatThrownBy(() -> processor.processEvaluation(response, evaluationContext()))
                .isInstanceOf(InvalidStructuredOutputException.class);
    }

    @Test
    void rejectsAnyActionFieldInFactsOnlyResponse() throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(validEvaluationJson());
        root.put("suggestedAction", "FOLLOW_UP");

        assertThatThrownBy(() -> processor.processEvaluation(root.toString(), evaluationContext()))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("schema");
    }

    @Test
    void rejectsMissingPointOutsideCurrentQuestionScope() throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(validEvaluationJson());
        ((ObjectNode) root.path("evaluation").path("missingRequiredPoints").get(0))
                .put("requirementRef", "required-unknown");

        assertThatThrownBy(() -> processor.processEvaluation(root.toString(), evaluationContext()))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("current-question scope");
    }

    @Test
    void optionalDepthPointCannotBecomeMissingRequiredPoint() throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(validEvaluationJson());
        ((ObjectNode) root.path("evaluation").path("missingRequiredPoints").get(0))
                .put("requirementRef", "optional-001");

        assertThatThrownBy(() -> processor.processEvaluation(root.toString(), evaluationContext()))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("current-question scope");
    }

    @Test
    void rejectsCrossFieldContradictionBetweenClearAndBlockingAmbiguity() throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(validEvaluationJson());
        ObjectNode evaluation = (ObjectNode) root.path("evaluation");
        evaluation.putArray("clarificationNeeds").addObject()
                .put("clarificationNeedId", "clarify-001")
                .put("evidenceRef", "answer-evidence-001")
                .put("unresolvedMeaning", "指代不清")
                .put("judgmentImpact", "BLOCKS_EVALUATION");

        assertThatThrownBy(() -> processor.processEvaluation(root.toString(), evaluationContext()))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("CLEAR interpretability");
    }

    @Test
    void validatesQuestionAgainstSystemDecisionDimensions() {
        var validated = processor.processQuestion(validQuestionJson(), questionContext(List.of()));

        assertThat(validated.question().questionId()).isEqualTo("question-002");
        assertThat(validated.question().questionKind()).isEqualTo(QuestionKind.DYNAMIC_FOLLOW_UP);
        assertThat(validated.question().trigger()).isEqualTo(QuestionTrigger.FOLLOW_UP);
        assertThat(validated.bundleDraft().question().focusRefs()).containsExactly("CAPABILITY:data.redis.cache");
        assertThat(validated.bundleDraft().assessmentPlan().requiredCriteria()).hasSize(1);
    }

    @Test
    void rejectsQuestionWhenLegacyCompatibilityCannotOverridePurpose() throws Exception {
        QuestionContract.Input invalid = new QuestionContract.Input(
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP,
                Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE,
                ReasonCode.REQUIRED_POINT_MISSING, false, false,
                SafeFocusDimension.RECOVERY, "如何处理缓存一致性？", List.of("缓存更新策略"),
                outputPolicy(), DynamicAction.DEEPEN);
        var context = new StructuredOutputProcessor.QuestionValidationContext(
                "op-question-002", "question-002", List.of(), invalid,
                "topic-001", "data.redis.cache", Set.of());

        assertThatThrownBy(() -> processor.processQuestion(validQuestionJson(), context))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("legacyAction");
    }

    @Test
    void rejectsModelAuthoredRoutingReferencesAndDuplicateText() throws Exception {
        ObjectNode root = (ObjectNode) mapper.readTree(validQuestionJson());
        root.putArray("sourceRefs").addObject().put("type", "CAPABILITY").put("id", "data.mysql.index");
        String fingerprint = StructuredOutputProcessor.questionFingerprint(
                root.path("questionText").asText());

        assertThatThrownBy(() -> processor.processQuestion(
                root.toString(), questionContext(List.of())))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("sourceRefs");
        assertThatThrownBy(() -> processor.processQuestion(
                validQuestionJson(), questionContext(List.of(fingerprint))))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("duplicates");
    }

    @Test
    void rejectsFreeTextCriterionCueAndUnknownFocusDimension() throws Exception {
        ObjectNode freeText = (ObjectNode) mapper.readTree(validQuestionJson());
        ObjectNode criterion = (ObjectNode) freeText.path("assessmentPlan")
                .path("requiredCriteria").get(0);
        criterion.put("safeFollowUpCue", "正确答案是使用延迟双删");
        assertThatThrownBy(() -> processor.processQuestion(freeText.toString(), questionContext(List.of())))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("safeFollowUpCue");

        ObjectNode unknown = (ObjectNode) mapper.readTree(validQuestionJson());
        ((ObjectNode) unknown.path("assessmentPlan").path("requiredCriteria").get(0))
                .put("safeFocusDimension", "EXPECTED_ANSWER");
        assertThatThrownBy(() -> processor.processQuestion(unknown.toString(), questionContext(List.of())))
                .isInstanceOf(InvalidStructuredOutputException.class)
                .hasMessageContaining("safeFocusDimension");
    }

    private StructuredOutputProcessor.EvaluationFactsValidationContext evaluationContext() {
        return new StructuredOutputProcessor.EvaluationFactsValidationContext(
                "op-turn-001", EVALUATION_REFS, "先更新数据库，再删除缓存",
                Set.of("data.redis.cache"), Set.of("required-001"));
    }

    private StructuredOutputProcessor.QuestionValidationContext questionContext(List<String> fingerprints) {
        QuestionContract.Input input = new QuestionContract.Input(
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP,
                Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE,
                ReasonCode.REQUIRED_POINT_MISSING, false, false,
                SafeFocusDimension.RECOVERY, "如何处理缓存一致性？", List.of("缓存更新策略"),
                outputPolicy(), DynamicAction.FOLLOW_UP);
        return new StructuredOutputProcessor.QuestionValidationContext(
                "op-question-002", "question-002", List.of(), input,
                "topic-001", "data.redis.cache", Set.copyOf(fingerprints));
    }

    private QuestionContract.OutputPolicy outputPolicy() {
        return new QuestionContract.OutputPolicy(
                "ZH-CN", 300, true, List.of("正确答案", "内部评价"));
    }

    private String validEvaluationJson() {
        return """
                {
                  "contractVersion":"2.0",
                  "operationId":"op-turn-001",
                  "evaluation":{
                    "answerStatus":"PARTIAL",
                    "relevance":"RELEVANT",
                    "correctness":"MOSTLY_CORRECT",
                    "completeness":"PARTIAL",
                    "depth":"SHALLOW",
                    "confidence":"HIGH",
                    "interpretability":"CLEAR",
                    "evidence":[{"evidenceId":"answer-evidence-001","quote":"先更新数据库","startOffset":0,"endOffset":6,"supports":["RELEVANCE","CORRECTNESS"]}],
                    "missingRequiredPoints":[{"missingPointId":"missing-001","description":"未说明删除缓存失败后的处理","requirementRef":"required-001","capabilityRef":"data.redis.cache"}],
                    "contradictions":[],
                    "clarificationNeeds":[],
                    "difficultyFit":"AT_LEVEL",
                    "coverageAssessment":"INSUFFICIENT"
                  }
                }
                """;
    }

    private String validQuestionJson() {
        return """
                {
                  "questionText":"如果删除缓存失败，你会怎样处理并验证最终一致性？",
                  "questionKind":"DYNAMIC_FOLLOW_UP",
                  "trigger":"FOLLOW_UP",
                  "difficulty":"INTERMEDIATE",
                  "assessmentPlan":{"requiredCriteria":[{"description":"说明删除缓存失败后的处理","safeFocusDimension":"RECOVERY"}],"optionalDepthPoints":[]},
                  "generationWarnings":[]
                }
                """;
    }

    private static ContractRef ref(ContractRef.RefType type, String id) {
        return new ContractRef(type, id, null);
    }
}

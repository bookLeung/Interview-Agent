package com.interviewagent.model.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.interviewagent.audit.ReasonCode;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v2.EvaluationContract;
import com.interviewagent.model.contract.v2.QuestionContract;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ContractV2SchemaTest {
    private static final Path CONTRACTS = Path.of("src/main/resources/contracts/v2");
    private final JsonContractSchemaValidator validator = new JsonContractSchemaValidator();
    private final ObjectMapper mapper = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    @Test
    void javaEvaluationInputMatchesFrozenV2Schema() throws Exception {
        EvaluationContract.Input input = new EvaluationContract.Input(
                new EvaluationContract.TopicContext(
                        "topic-001", "缓存一致性", Difficulty.INTERMEDIATE,
                        List.of("data.redis.cache")),
                new EvaluationContract.QuestionContext(
                        "question-001", "如何处理缓存一致性？",
                        QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START,
                        List.of(ref(ContractRef.RefType.CAPABILITY, "data.redis.cache")),
                        List.of("required-001")),
                new EvaluationContract.AnswerContext(
                        "answer-001", AnswerStatus.NORMAL, "先更新数据库"),
                List.of(), List.of(),
                List.of(new EvaluationContract.CapabilityContext(
                        "data.redis.cache", "缓存", "缓存一致性")),
                List.of(new EvaluationContract.RequiredPointContext(
                        "required-001", "说明失败处理", "data.redis.cache")),
                List.of(new EvaluationContract.OptionalDepthPointContext(
                        "optional-001", "讨论极端并发", "data.redis.cache")),
                AssessmentMode.FROZEN_PLAN,
                0, false);

        assertThat(validateVersioned("answer-evaluation-input.schema.json", input)).isEmpty();
    }

    @Test
    void legacyEvaluationInputRequiresBothAssessmentListsToBeEmpty() throws Exception {
        EvaluationContract.Input legacy = evaluationInput(
                AssessmentMode.LEGACY_UNPLANNED, List.of(), List.of());
        assertThat(validateVersioned("answer-evaluation-input.schema.json", legacy)).isEmpty();

        EvaluationContract.Input legacyWithPlannedPoint = evaluationInput(
                AssessmentMode.LEGACY_UNPLANNED, List.of("required-001"),
                List.of(new EvaluationContract.RequiredPointContext(
                        "required-001", "说明失败处理", "data.redis.cache")));
        assertThat(validateVersioned("answer-evaluation-input.schema.json", legacyWithPlannedPoint))
                .isNotEmpty();
    }

    @Test
    void frozenPlanEvaluationInputRequiresResolvableRequiredPoints() throws Exception {
        EvaluationContract.Input invalid = evaluationInput(
                AssessmentMode.FROZEN_PLAN, List.of(), List.of());
        assertThat(validateVersioned("answer-evaluation-input.schema.json", invalid)).isNotEmpty();
    }

    @Test
    void evaluationInputAcceptsCurrentAndLegacyQuestionTriggersButRejectsUnknownTrigger() throws Exception {
        EvaluationContract.Input input = evaluationInput(
                AssessmentMode.FROZEN_PLAN, List.of("required-001"),
                List.of(new EvaluationContract.RequiredPointContext(
                        "required-001", "说明失败处理", "data.redis.cache")));

        for (QuestionTrigger trigger : QuestionTrigger.values()) {
            ObjectNode serialized = serializedEvaluationInput(input);
            ((ObjectNode) serialized.path("currentQuestion")).put("trigger", trigger.name());
            assertThat(validator.validate(CONTRACTS.resolve("answer-evaluation-input.schema.json"), serialized))
                    .as("trigger %s should be accepted", trigger)
                    .isEmpty();
        }

        ObjectNode invalid = serializedEvaluationInput(input);
        ((ObjectNode) invalid.path("currentQuestion")).put("trigger", "UNKNOWN_TRIGGER");
        assertThat(validator.validate(CONTRACTS.resolve("answer-evaluation-input.schema.json"), invalid))
                .isNotEmpty();
    }

    @Test
    void javaQuestionInputMatchesFrozenV2Schema() throws Exception {
        ContractRef missing = ref(ContractRef.RefType.MISSING_POINT, "missing-001");
        QuestionContract.Input input = new QuestionContract.Input(
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP,
                Difficulty.INTERMEDIATE, Difficulty.INTERMEDIATE,
                ReasonCode.REQUIRED_POINT_MISSING, false, false,
                SafeFocusDimension.RECOVERY, "如何处理缓存一致性？", List.of(),
                new QuestionContract.OutputPolicy(
                        "ZH-CN", 300, true, List.of("正确答案")),
                DynamicAction.FOLLOW_UP);

        assertThat(validateVersioned("question-generation-input.schema.json", input)).isEmpty();
    }

    @Test
    void physicalEvaluationResponseRejectsLegacySuggestionField() throws Exception {
        ObjectNode response = (ObjectNode) mapper.readTree("""
                {"contractVersion":"2.0","operationId":"op-001","evaluation":{}}
                """);
        assertThat(validator.validate(
                CONTRACTS.resolve("evaluation-response.schema.json"), response)).isEmpty();

        response.putObject("suggestion").put("suggestedAction", "FOLLOW_UP");

        assertThat(validator.validate(
                CONTRACTS.resolve("evaluation-response.schema.json"), response)).isNotEmpty();
    }

    private List<String> validateVersioned(String schemaName, Object input) throws Exception {
        JsonNode serialized = mapper.readTree(mapper.writeValueAsBytes(serializedVersioned(input)));
        return validator.validate(CONTRACTS.resolve(schemaName), serialized);
    }

    private ObjectNode serializedEvaluationInput(EvaluationContract.Input input) {
        return serializedVersioned(input);
    }

    private ObjectNode serializedVersioned(Object input) {
        ObjectNode node = mapper.valueToTree(input);
        node.put("contractVersion", "2.0");
        node.put("operationId", "op-001");
        return node;
    }

    private EvaluationContract.Input evaluationInput(
            AssessmentMode mode, List<String> requiredPointRefs,
            List<EvaluationContract.RequiredPointContext> requiredPoints) {
        return new EvaluationContract.Input(
                new EvaluationContract.TopicContext("topic-001", "缓存一致性",
                        Difficulty.INTERMEDIATE, List.of("data.redis.cache")),
                new EvaluationContract.QuestionContext("question-001", "如何处理缓存一致性？",
                        QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START,
                        List.of(ref(ContractRef.RefType.CAPABILITY, "data.redis.cache")),
                        requiredPointRefs),
                new EvaluationContract.AnswerContext("answer-001", AnswerStatus.NORMAL, "先更新数据库"),
                List.of(), List.of(),
                List.of(new EvaluationContract.CapabilityContext(
                        "data.redis.cache", "缓存", "缓存一致性")),
                requiredPoints, List.of(), mode, 0, false);
    }

    private static ContractRef ref(ContractRef.RefType type, String id) {
        return new ContractRef(type, id, null);
    }
}


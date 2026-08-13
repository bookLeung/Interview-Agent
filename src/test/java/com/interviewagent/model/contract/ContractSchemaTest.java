package com.interviewagent.model.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ContractSchemaTest {
    private static final Path CONTRACTS = Path.of("src/main/resources/contracts/v1");
    private final JsonContractSchemaValidator validator = new JsonContractSchemaValidator();
    private final ObjectMapper mapper = new ObjectMapper();

    static Stream<Arguments> validOutputFixtures() {
        return Stream.of(
                Arguments.of("resume-profile.schema.json", "fixtures/profiles/java-backend-profile.v1.json"),
                Arguments.of("interview-plan.schema.json", "fixtures/plans/five-topic-plan.v1.json"),
                Arguments.of("answer-evaluation.schema.json", "fixtures/mock-model/answer-evaluation.partial.v1.json"),
                Arguments.of("action-suggestion.schema.json", "fixtures/mock-model/action-suggestion.follow-up.v1.json"),
                Arguments.of("generated-question.schema.json", "fixtures/mock-model/generated-question.follow-up.v1.json")
        );
    }

    @ParameterizedTest
    @MethodSource("validOutputFixtures")
    void outputFixturesConformToVersionedContracts(String schema, String fixture) throws Exception {
        assertThat(validator.validate(CONTRACTS.resolve(schema), Path.of(fixture))).isEmpty();
    }

    static Stream<Arguments> validInputs() {
        return Stream.of(
                Arguments.of("resume-parse-input.schema.json", """
                        {"contractVersion":"1.0","operationId":"op-resume","sanitizedResumeText":"Java 后端项目，使用 Spring Boot。","languageHint":"MIXED","capabilityCatalogVersion":"1.0"}
                        """),
                Arguments.of("plan-generation-input.schema.json", """
                        {"contractVersion":"1.0","operationId":"op-plan","resumeProfileRef":{"type":"RESUME_PROFILE","id":"profile-001","version":1},"sanitizedJdText":null,"capabilityCatalog":{"version":"1.0","scope":"JAVA_BACKEND_CAMPUS","capabilityIds":["java.language"]},"planningPolicy":{"topicCount":5,"withInternshipQuota":{"INTERNSHIP":2,"PROJECT":2,"INDEPENDENT_FOUNDATION":1},"withoutInternshipQuota":{"PROJECT":3,"INDEPENDENT_FOUNDATION":2},"allowedDifficulties":["BASIC","INTERMEDIATE","ADVANCED"],"sourcePriority":["INTERNSHIP","PROJECT","EXPERIENCE_RELATED_FOUNDATION","INDEPENDENT_FOUNDATION"]}}
                        """),
                Arguments.of("answer-evaluation-input.schema.json", """
                        {"contractVersion":"1.0","operationId":"op-eval","currentTopic":{"topicId":"topic-001","objective":"考察缓存一致性","difficulty":"INTERMEDIATE","capabilityIds":["data.redis.cache"]},"currentQuestion":{"questionId":"question-001","questionText":"如何处理缓存一致性？","questionKind":"MAIN","trigger":"INTERVIEW_START","focusRefs":[{"type":"CAPABILITY","id":"data.redis.cache"}]},"answer":{"answerId":"answer-001","submissionStatus":"NORMAL","answerText":"先更新数据库再删除缓存。"},"priorTurns":[],"relevantResumeEvidence":[],"capabilityNodes":[{"capabilityId":"data.redis.cache","name":"缓存设计","description":"缓存一致性与异常处理"}],"knownMissingPoints":[],"followUpCount":0,"simplifyUsed":false,"previousAction":null}
                        """),
                Arguments.of("action-suggestion-input.schema.json", """
                        {"contractVersion":"1.0","operationId":"op-action","evaluationRef":{"type":"EVALUATION","id":"evaluation-001","version":1},"topicId":"topic-001","currentDifficulty":"INTERMEDIATE","followUpCount":0,"totalQuestionCount":1,"remainingTopicCount":4,"remainingQuestionBudget":11,"simplifyUsed":false,"consecutiveOffTopicCount":0,"coverageAssessment":"INSUFFICIENT","actionVocabulary":["CLARIFY","FOLLOW_UP","DEEPEN","SIMPLIFY","SWITCH_TOPIC"]}
                        """),
                Arguments.of("question-generation-input.schema.json", """
                        {"contractVersion":"1.0","operationId":"op-question","finalDecision":{"suggestedAction":"FOLLOW_UP","finalAction":"FOLLOW_UP","allowedActionsAtDecision":["FOLLOW_UP","SWITCH_TOPIC"],"overrideReasonCode":"NONE","difficultyBefore":"INTERMEDIATE","difficultyAfter":"INTERMEDIATE","closeCurrentTopic":false,"endInterview":false,"nextTopicId":null,"targetFocusRefs":[{"type":"MISSING_POINT","id":"missing-001"}],"shortDecisionBasis":"关键异常路径尚未覆盖"},"topic":{"topicId":"topic-001","objective":"考察缓存一致性","sourceRefs":[{"type":"CAPABILITY","id":"data.redis.cache"}],"difficulty":"INTERMEDIATE"},"latestFocusRefs":[{"type":"MISSING_POINT","id":"missing-001"}],"priorQuestionSummaries":["缓存更新策略"],"interviewQuestionFingerprints":["0123456789abcdef"],"outputPolicy":{"language":"ZH-CN","maxLength":300,"singleQuestion":true,"forbiddenPhrases":["正确答案是"]}}
                        """)
        );
    }

    @ParameterizedTest
    @MethodSource("validInputs")
    void inputsConformToVersionedContracts(String schema, String json) throws Exception {
        assertThat(validator.validate(CONTRACTS.resolve(schema), mapper.readTree(json))).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("validInputs")
    void inputsRejectMissingRequiredOperationId(String schema, String json) throws Exception {
        ObjectNode invalid = (ObjectNode) mapper.readTree(json);
        invalid.remove("operationId");
        assertThat(validator.validate(CONTRACTS.resolve(schema), invalid)).isNotEmpty();
    }

    @Test
    void evaluationRejectsUnknownEnumAndUnexpectedFields() throws Exception {
        ObjectNode invalid = (ObjectNode) mapper.readTree(Path.of("fixtures/mock-model/answer-evaluation.partial.v1.json").toFile());
        ((ObjectNode) invalid.path("result")).put("confidence", "CERTAIN").put("score", 99);

        List<String> errors = validator.validate(CONTRACTS.resolve("answer-evaluation.schema.json"), invalid);

        assertThat(errors).hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void planRejectsWrongTopicCount() throws Exception {
        ObjectNode invalid = (ObjectNode) mapper.readTree(Path.of("fixtures/plans/five-topic-plan.v1.json").toFile());
        ((com.fasterxml.jackson.databind.node.ArrayNode) invalid.path("result").path("topics")).remove(4);

        assertThat(validator.validate(CONTRACTS.resolve("interview-plan.schema.json"), invalid)).isNotEmpty();
    }

    @Test
    void answerInputRejectsMoreThanFourThousandCharacters() throws Exception {
        JsonNode valid = mapper.readTree(validInputs().filter(a -> a.get()[0].equals("answer-evaluation-input.schema.json"))
                .findFirst().orElseThrow().get()[1].toString());
        ((ObjectNode) valid.path("answer")).put("answerText", "a".repeat(4001));

        assertThat(validator.validate(CONTRACTS.resolve("answer-evaluation-input.schema.json"), valid)).isNotEmpty();
    }

    @Test
    void auditEventRequiresTypedMetadataAndRejectsUnknownReasonCode() throws Exception {
        ObjectNode valid = (ObjectNode) mapper.readTree("""
                {"eventId":"event-001","sessionId":"session-001","sequence":1,"eventType":"INTERVIEW_CREATED","occurredAt":"2026-07-17T08:00:00Z","correlationId":"corr-001","causationId":null,"operationId":"op-001","idempotencyKeyRef":"idem-001","producerRole":"APPLICATION_SERVICE","componentVersion":"0.1.0","contractVersion":"1.0","modelProvider":null,"modelName":null,"modelConfigVersion":null,"promptVersion":null,"fixtureId":null,"inputRefs":[],"outputRefs":[{"type":"SNAPSHOT","id":"snapshot-001","version":1}],"sessionVersionBefore":0,"sessionVersionAfter":1,"status":"COMMITTED","durationMs":3,"retryIndex":0,"errorCategory":null,"reasonCode":"NONE","shortBasis":"场次上下文已创建"}
                """);
        Path schema = CONTRACTS.resolve("audit-event.schema.json");
        assertThat(validator.validate(schema, valid)).isEmpty();

        valid.put("reasonCode", "FREE_TEXT_REASON");
        assertThat(validator.validate(schema, valid)).isNotEmpty();
    }
}

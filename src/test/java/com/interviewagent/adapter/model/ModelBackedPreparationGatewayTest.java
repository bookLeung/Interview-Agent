package com.interviewagent.adapter.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.application.preparation.PreparationProcessingContext;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogLoader;
import com.interviewagent.domain.Difficulty;
import com.interviewagent.domain.LanguageHint;
import com.interviewagent.domain.ProducerRole;
import com.interviewagent.domain.TopicSourceType;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import com.interviewagent.model.gateway.ModelErrorCategory;
import com.interviewagent.model.gateway.ModelGateway;
import com.interviewagent.model.gateway.ModelGatewayException;
import com.interviewagent.model.gateway.ModelInvocationMetadata;
import com.interviewagent.model.gateway.ModelInvocationRecord;
import com.interviewagent.model.gateway.ModelRequest;
import com.interviewagent.model.gateway.ModelResponse;
import com.interviewagent.model.gateway.ModelTokenUsage;
import com.interviewagent.model.gateway.OperationDeadline;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelBackedPreparationGatewayTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-20T08:00:00Z"), ZoneOffset.UTC);
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validatesResumeThenPlanAndReturnsApplicationWrappedContracts() throws Exception {
        CapabilityCatalog catalog = catalog();
        QueueModelGateway model = new QueueModelGateway(
                preparationResponse("fixtures/profiles/java-backend-profile.v1.json"),
                preparationResponse("fixtures/plans/five-topic-plan.v1.json"));
        List<ModelInvocationRecord> failures = new ArrayList<>();
        AtomicInteger ids = new AtomicInteger();
        ModelBackedPreparationGateway gateway = new ModelBackedPreparationGateway(
                model, new StructuredPromptTemplates(), new StructuredOutputProcessor(), failures::add,
                prefix -> prefix + "-" + ids.incrementAndGet());
        List<String> topicIds = List.of("topic-001", "topic-002", "topic-003", "topic-004", "topic-005");
        String resumeText = Files.readString(Path.of("fixtures/profiles/sanitized-resume.v1.txt")).stripTrailing();
        ResumeContract.Input resumeInput = new ResumeContract.Input(resumeText, LanguageHint.MIXED,
                catalog.catalogVersion());

        var parsed = gateway.parseResume(context(topicIds,
                        List.of(ref(ContractRef.RefType.SNAPSHOT, "sanitized-resume-001", 1))),
                resumeInput, catalog);
        PlanContract.Input planInput = planInput(parsed.profile(), catalog);
        var planned = gateway.generatePlan(context(topicIds, List.of(
                        ref(ContractRef.RefType.RESUME_PROFILE, parsed.profile().profileId(),
                                parsed.profile().profileVersion()),
                        ref(ContractRef.RefType.SNAPSHOT, "catalog-1.0", 1))),
                planInput, parsed.profile(), catalog);

        assertThat(parsed.contract().operationId()).isEqualTo("preparation-001");
        assertThat(parsed.contract().producerRole()).isEqualTo(ProducerRole.RESUME_PARSER);
        assertThat(planned.contract().producerRole()).isEqualTo(ProducerRole.PLANNER);
        assertThat(planned.domainPlan().topics()).hasSize(5);
        assertThat(planned.plan().topics()).extracting(PlanContract.Topic::topicId)
                .containsExactlyElementsOf(topicIds);
        assertThat(failures).isEmpty();
        assertThat(model.requests).extracting(ModelRequest::producerRole)
                .containsExactly(ProducerRole.RESUME_PARSER, ProducerRole.PLANNER);
        assertThat(model.requests.getFirst().userPrompt())
                .contains("profile-001", "完整 Java 后端能力树", "负责 Java、Spring Boot", "校园预约系统")
                .doesNotContain("高级 Java 工程师 JD 内容");
        assertThat(model.requests.getLast().userPrompt())
                .contains("plan-001", "topic-005", "已验证 ResumeProfile", "data.redis.cache");
    }

    @Test
    void rejectsModelChosenDurableProfileIdAndRecordsSafeFailure() throws Exception {
        CapabilityCatalog catalog = catalog();
        ObjectNode response = (ObjectNode) mapper.readTree(
                preparationResponse("fixtures/profiles/java-backend-profile.v1.json"));
        ((ObjectNode) response.path("result")).put("profileId", "model-chosen-id");
        QueueModelGateway model = new QueueModelGateway(mapper.writeValueAsString(response));
        List<ModelInvocationRecord> failures = new ArrayList<>();
        ModelBackedPreparationGateway gateway = new ModelBackedPreparationGateway(
                model, new StructuredPromptTemplates(), new StructuredOutputProcessor(), failures::add,
                prefix -> prefix + "-001");
        String resumeText = Files.readString(Path.of("fixtures/profiles/sanitized-resume.v1.txt")).stripTrailing();

        assertThatThrownBy(() -> gateway.parseResume(context(
                        List.of("topic-001", "topic-002", "topic-003", "topic-004", "topic-005"),
                        List.of(ref(ContractRef.RefType.SNAPSHOT, "resume-001", 1))),
                new ResumeContract.Input(resumeText, LanguageHint.MIXED, catalog.catalogVersion()), catalog))
                .isInstanceOf(ModelGatewayException.class)
                .extracting(exception -> ((ModelGatewayException) exception).category())
                .isEqualTo(ModelErrorCategory.INVALID_MODEL_OUTPUT);
        assertThat(failures).singleElement().satisfies(record -> {
            assertThat(record.errorCategory()).isEqualTo(ModelErrorCategory.INVALID_MODEL_OUTPUT);
            assertThat(record.metadata().provider()).isEqualTo("FAKE");
            assertThat(record.inputRefs()).hasSize(1);
        });
    }

    @Test
    void rejectsSchemaValidPlanThatViolatesDeterministicSourceQuota() throws Exception {
        CapabilityCatalog catalog = catalog();
        ObjectNode planResponse = (ObjectNode) mapper.readTree(
                preparationResponse("fixtures/plans/five-topic-plan.v1.json"));
        ObjectNode secondTopic = (ObjectNode) planResponse.path("result").path("topics").get(1);
        secondTopic.put("sourceType", "PROJECT");
        ((ObjectNode) secondTopic.path("sourceRefs").get(0)).put("id", "exp-project-001");
        secondTopic.put("priorityReasonCode", "PROJECT_PRIORITY");
        QueueModelGateway model = new QueueModelGateway(
                preparationResponse("fixtures/profiles/java-backend-profile.v1.json"),
                mapper.writeValueAsString(planResponse));
        List<ModelInvocationRecord> failures = new ArrayList<>();
        ModelBackedPreparationGateway gateway = new ModelBackedPreparationGateway(
                model, new StructuredPromptTemplates(), new StructuredOutputProcessor(), failures::add,
                prefix -> prefix + "-001");
        List<String> topicIds = List.of("topic-001", "topic-002", "topic-003", "topic-004", "topic-005");
        String resumeText = Files.readString(Path.of("fixtures/profiles/sanitized-resume.v1.txt")).stripTrailing();
        var parsed = gateway.parseResume(context(topicIds,
                        List.of(ref(ContractRef.RefType.SNAPSHOT, "resume-001", 1))),
                new ResumeContract.Input(resumeText, LanguageHint.MIXED, catalog.catalogVersion()), catalog);

        assertThatThrownBy(() -> gateway.generatePlan(context(topicIds, List.of(
                                ref(ContractRef.RefType.RESUME_PROFILE, parsed.profile().profileId(), 1),
                                ref(ContractRef.RefType.SNAPSHOT, "catalog-1.0", 1))),
                        planInput(parsed.profile(), catalog), parsed.profile(), catalog))
                .isInstanceOf(ModelGatewayException.class)
                .extracting(exception -> ((ModelGatewayException) exception).category())
                .isEqualTo(ModelErrorCategory.INVALID_MODEL_OUTPUT);
        assertThat(failures).singleElement()
                .extracting(ModelInvocationRecord::errorCategory)
                .isEqualTo(ModelErrorCategory.INVALID_MODEL_OUTPUT);
    }

    private PreparationProcessingContext context(List<String> topicIds, List<ContractRef> inputRefs) {
        return new PreparationProcessingContext("session-001", "preparation-001",
                OperationDeadline.after(CLOCK, Duration.ofSeconds(60)), 0,
                "profile-001", 1, "plan-001", 1, topicIds, inputRefs);
    }

    private PlanContract.Input planInput(ResumeContract.Profile profile, CapabilityCatalog catalog) {
        return new PlanContract.Input(
                ref(ContractRef.RefType.RESUME_PROFILE, profile.profileId(), profile.profileVersion()),
                null,
                new PlanContract.CapabilityCatalogView(catalog.catalogVersion(), catalog.scope(),
                        catalog.nodes().stream().map(CapabilityCatalog.CapabilityNode::id).toList()),
                new PlanContract.PlanningPolicy(5,
                        Map.of(TopicSourceType.INTERNSHIP, 2, TopicSourceType.PROJECT, 2,
                                TopicSourceType.INDEPENDENT_FOUNDATION, 1),
                        Map.of(TopicSourceType.PROJECT, 3, TopicSourceType.INDEPENDENT_FOUNDATION, 2),
                        List.of(Difficulty.BASIC, Difficulty.INTERMEDIATE, Difficulty.ADVANCED),
                        List.of(TopicSourceType.INTERNSHIP, TopicSourceType.PROJECT,
                                TopicSourceType.EXPERIENCE_RELATED_FOUNDATION,
                                TopicSourceType.INDEPENDENT_FOUNDATION)));
    }

    private CapabilityCatalog catalog() throws Exception {
        return new CapabilityCatalogLoader().loadClasspath("/capabilities/java-backend-campus-v1.yaml");
    }

    private String preparationResponse(String fixturePath) throws Exception {
        JsonNode fixture = mapper.readTree(Path.of(fixturePath).toFile());
        ObjectNode response = mapper.createObjectNode();
        response.set("result", fixture.path("result"));
        response.set("warnings", fixture.path("warnings"));
        return mapper.writeValueAsString(response);
    }

    private static ContractRef ref(ContractRef.RefType type, String id, Integer version) {
        return new ContractRef(type, id, version);
    }

    private static final class QueueModelGateway implements ModelGateway {
        private final ArrayDeque<String> outputs;
        private final List<ModelRequest> requests = new ArrayList<>();

        private QueueModelGateway(String... outputs) {
            this.outputs = new ArrayDeque<>(List.of(outputs));
        }

        @Override
        public ModelResponse invokeOnce(ModelRequest request, OperationDeadline deadline) {
            requests.add(request);
            ModelInvocationMetadata metadata = new ModelInvocationMetadata(
                    "FAKE", "cn-beijing", "fake-host-v1", "qwen3.7-plus-2026-05-26",
                    "qwen3.7-plus-2026-05-26", request.modelConfigVersion(), request.promptVersion(),
                    request.contractVersion(), "response-" + requests.size(), "stop",
                    new ModelTokenUsage(100, 200, 300), CLOCK.instant(), CLOCK.instant(),
                    request.attemptIndex(), 200, null);
            return new ModelResponse(outputs.removeFirst(), metadata);
        }
    }
}

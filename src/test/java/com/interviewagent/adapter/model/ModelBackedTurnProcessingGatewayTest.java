package com.interviewagent.adapter.model;

import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.application.TurnProcessingContext;
import com.interviewagent.domain.*;
import com.interviewagent.model.gateway.*;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ModelBackedTurnProcessingGatewayTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-19T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void validatesSupplierNeutralResponsesAndReturnsContractsWithSafeInvocationMetadata() {
        QueueModelGateway model = new QueueModelGateway(validEvaluation(), validQuestion());
        AtomicInteger ids = new AtomicInteger();
        ModelBackedTurnProcessingGateway gateway = new ModelBackedTurnProcessingGateway(
                model, new StructuredPromptTemplates(), new StructuredOutputProcessor(),
                ModelInvocationRecorder.NO_OP, prefix -> prefix + "-" + ids.incrementAndGet());
        InterviewSession accepted = acceptedSession();
        OperationDeadline deadline = OperationDeadline.after(CLOCK, Duration.ofSeconds(30));

        var evaluated = gateway.evaluate(
                new TurnProcessingContext(accepted.sessionId(), "work-001", deadline, 0),
                accepted, accepted.pendingAnswer(), assessmentPlan());
        FinalActionDecision decision = new DecisionPolicy().decide(
                new DecisionContext(Difficulty.INTERMEDIATE, 0, 1, 4,
                        false, 0, "topic-002", Difficulty.INTERMEDIATE),
                evaluated.evaluation());
        var generated = gateway.generateQuestion(
                new TurnProcessingContext(accepted.sessionId(), "work-001", deadline, 0),
                accepted, decision, new SafeFollowUpCue(
                        decision.questionPurpose(), "data.mysql.transaction", SafeFocusDimension.RECOVERY));

        assertThat(evaluated.evaluationContract()).isNotNull();
        assertThat(decision.legacyAction()).isEqualTo(DynamicAction.FOLLOW_UP);
        assertThat(decision.legacyActionSource())
                .isEqualTo(LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
        assertThat(generated.contract()).isNotNull();
        assertThat(generated.question().questionText()).contains("删除缓存失败");
        assertThat(evaluated.invocation().metadata().provider()).isEqualTo("FAKE");
        assertThat(evaluated.invocation().metadata().contractVersion()).isEqualTo("2.0");
        assertThat(generated.bundleDraft().assessmentPlan().requiredCriteria()).hasSize(1);
        assertThat(generated.invocation().metadata().promptVersion()).isEqualTo("question-current-question-generation-v7");
        ModelRequest generatorRequest = model.requests.get(1);
        assertThat(generatorRequest.inputRefs()).isEmpty();
        assertThat(generatorRequest.userPrompt())
                .contains("\"candidateVisibleCurrentQuestion\":\"如何处理缓存一致性？\"")
                .doesNotContain("data.mysql.transaction", "MySQL 事务与 MVCC", "MVCC",
                        "PRIVATE_MVCC_CRITERION", "PRIVATE_CONCURRENCY_CRITERION",
                        "TOPIC_OBJECTIVE_MVCC_SENTINEL", "EVALUATION_MVCC_SENTINEL",
                        "required-1", "missing-001", "evaluation-");
        assertThat(count(generatorRequest.userPrompt(), "如何处理缓存一致性？")).isEqualTo(1);
        assertThat(model.calls).hasValue(2);
        assertThat(model.requests).allSatisfy(request ->
                assertThat(request.modelConfigVersion()).isEqualTo("qwen37-plus-nonthinking-json-v1"));
    }

    @Test
    void supportsAnIsolatedProviderConfigurationVersionWithoutChangingTheDefault() {
        QueueModelGateway model = new QueueModelGateway(validEvaluation());
        ModelBackedTurnProcessingGateway gateway = new ModelBackedTurnProcessingGateway(
                model, new StructuredPromptTemplates(), new StructuredOutputProcessor(),
                ModelInvocationRecorder.NO_OP, prefix -> prefix, "mimo-v2.5-json-nonthinking-v1");
        InterviewSession accepted = acceptedSession();

        gateway.evaluate(new TurnProcessingContext(accepted.sessionId(), "work-001",
                        OperationDeadline.after(CLOCK, Duration.ofSeconds(30)), 0),
                accepted, accepted.pendingAnswer(), assessmentPlan());

        assertThat(model.requests).singleElement().satisfies(request ->
                assertThat(request.modelConfigVersion()).isEqualTo("mimo-v2.5-json-nonthinking-v1"));
    }

    private InterviewSession acceptedSession() {
        List<PlannedTopic> topics = List.of(
                topic("topic-001", 1), topic("topic-002", 2), topic("topic-003", 3),
                topic("topic-004", 4), topic("topic-005", 5));
        InterviewEngine engine = new InterviewEngine();
        InterviewSession ready = engine.createReady("session-001", "profile-001",
                new InterviewPlanDefinition("plan-001", 1, topics));
        InterviewQuestion first = new InterviewQuestion("question-001", "如何处理缓存一致性？",
                QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START, "topic-001", Difficulty.INTERMEDIATE,
                List.of("CAPABILITY:data.mysql.transaction"), List.of("CAPABILITY:data.mysql.transaction"));
        return engine.acceptAnswer(engine.start(ready, first), "answer-001", "question-001",
                "先更新数据库，再删除缓存");
    }

    private PlannedTopic topic(String id, int order) {
        return new PlannedTopic(id, order, TopicSourceType.PROJECT, "主题" + order,
                order == 1 ? "TOPIC_OBJECTIVE_MVCC_SENTINEL" : "目标" + order,
                List.of("data.mysql.transaction"), Difficulty.INTERMEDIATE);
    }

    private QuestionAssessmentPlan assessmentPlan() {
        return new QuestionAssessmentPlan("assessment-plan-001", "question-001", AssessmentMode.FROZEN_PLAN,
                List.of("data.mysql.transaction"),
                List.of(new AssessmentCriterion("required-1", "PRIVATE_MVCC_CRITERION",
                        "data.mysql.transaction", QuestionPurpose.FILL_REQUIRED_GAP,
                        SafeFocusDimension.RECOVERY, "MySQL 事务与 MVCC")),
                List.of(new AssessmentCriterion("optional-1", "PRIVATE_CONCURRENCY_CRITERION",
                        "data.mysql.transaction", QuestionPurpose.ADD_CONSTRAINT,
                        SafeFocusDimension.CONCURRENCY_CONFLICT, "MySQL 事务与 MVCC")),
                QuestionBundleSource.MODEL_DRAFT_VALIDATED, QuestionOriginType.DYNAMIC_MODEL_DRAFT,
                "work-001", 1, 1, CLOCK.instant());
    }

    private String validEvaluation() {
        return """
                {"contractVersion":"2.0","operationId":"work-001",
                 "evaluation":{"answerStatus":"PARTIAL","relevance":"RELEVANT","correctness":"MOSTLY_CORRECT",
                 "completeness":"PARTIAL","depth":"SHALLOW","confidence":"HIGH",
                 "interpretability":"CLEAR",
                 "evidence":[{"evidenceId":"answer-evidence-001","quote":"先更新数据库","startOffset":0,"endOffset":6,"supports":["RELEVANCE","CORRECTNESS"]}],
                 "missingRequiredPoints":[{"missingPointId":"missing-001","description":"EVALUATION_MVCC_SENTINEL",
                 "requirementRef":"required-1","capabilityRef":"data.mysql.transaction"}],
                 "contradictions":[],"clarificationNeeds":[],
                 "difficultyFit":"AT_LEVEL","coverageAssessment":"INSUFFICIENT"}}
                """;
    }

    private String validQuestion() {
        return """
                {"questionText":"如果删除缓存失败，你会怎样处理并验证最终一致性？",
                 "questionKind":"DYNAMIC_FOLLOW_UP","trigger":"FOLLOW_UP",
                 "difficulty":"INTERMEDIATE",
                 "assessmentPlan":{"requiredCriteria":[{"description":"说明失败处理","safeFocusDimension":"RECOVERY"}],"optionalDepthPoints":[]},
                 "generationWarnings":[]}
                """;
    }

    private static final class QueueModelGateway implements ModelGateway {
        private final ArrayDeque<String> outputs;
        private final AtomicInteger calls = new AtomicInteger();
        private final List<ModelRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();

        private QueueModelGateway(String... outputs) {
            this.outputs = new ArrayDeque<>(List.of(outputs));
        }

        @Override
        public ModelResponse invokeOnce(ModelRequest request, OperationDeadline deadline) {
            calls.incrementAndGet();
            requests.add(request);
            ModelInvocationMetadata metadata = new ModelInvocationMetadata(
                    "FAKE", "cn-beijing", "fake-host-v1", "qwen3.7-plus-2026-05-26",
                    "qwen3.7-plus-2026-05-26", request.modelConfigVersion(), request.promptVersion(),
                    request.contractVersion(), "response-" + calls.get(), "stop",
                    new ModelTokenUsage(20, 30, 50), CLOCK.instant(), CLOCK.instant(),
                    request.attemptIndex(), 200, null);
            return new ModelResponse(outputs.removeFirst(), metadata);
        }
    }

    private int count(String value, String needle) {
        return (value.length() - value.replace(needle, "").length()) / needle.length();
    }
}


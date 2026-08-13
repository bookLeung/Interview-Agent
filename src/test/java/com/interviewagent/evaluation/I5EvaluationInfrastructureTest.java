package com.interviewagent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.adapter.model.ModelBackedTurnProcessingGateway;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.application.EvaluationResult;
import com.interviewagent.application.GeneratedQuestionResult;
import com.interviewagent.application.TurnProcessingContext;
import com.interviewagent.application.TurnProcessingGateway;
import com.interviewagent.domain.*;
import com.interviewagent.model.gateway.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class I5EvaluationInfrastructureTest {
    private static final Instant NOW = Instant.parse("2026-07-20T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @TempDir
    Path temporaryDirectory;

    @Test
    void budgetUsesActualTokensAndStopsBeforeWorstCaseNextRequest() {
        java.util.List<BudgetedModelGateway.BudgetSnapshot> checkpoints = new java.util.ArrayList<>();
        ModelGateway delegate = (request, deadline) -> new ModelResponse("{}", metadata(40, 10));
        BudgetedModelGateway budgeted = new BudgetedModelGateway(
                delegate, new BigDecimal("0.001"), checkpoints::add);

        budgeted.invokeOnce(request(20), OperationDeadline.after(
                CLOCK, java.time.Duration.ofSeconds(10)));

        assertThat(budgeted.snapshot().estimatedActualCostCny()).isEqualByComparingTo("0.000160");
        assertThat(checkpoints).hasSize(2);
        assertThatThrownBy(() -> budgeted.invokeOnce(request(100),
                OperationDeadline.after(CLOCK, java.time.Duration.ofSeconds(10))))
                .isInstanceOf(EvaluationBudgetExceededException.class);
    }

    @Test
    void draftV2DatasetCannotAuthorizePaidAcceptance() {
        SingleTurnEvalDatasetV2 draft = new SingleTurnEvalDatasetV2(
                "2.0", "DRAFT", "2.0", null, null, List.of(), List.of());

        assertThatThrownBy(draft::requireFrozenForPaidRun)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("freeze approval");
    }

    @Test
    void v2RunnerScoresFactsAndSystemDecisionSeparatelyWithOneSharedRetry() {
        AtomicInteger evaluations = new AtomicInteger();
        TurnProcessingGateway gateway = new TurnProcessingGateway() {
            @Override
            public EvaluationResult evaluate(TurnProcessingContext context,
                                             InterviewSession session,
                                             InterviewAnswer answer,
                                             QuestionAssessmentPlan assessmentPlan) {
                if (evaluations.getAndIncrement() == 0) {
                    throw new ModelGatewayException(
                            ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE, "scripted retry");
                }
                return new EvaluationResult(partialEvaluation());
            }

            @Override
            public GeneratedQuestionResult generateQuestion(
                    TurnProcessingContext context,
                    InterviewSession session,
                    FinalActionDecision decision,
                    SafeFollowUpCue safeCue) {
                String ref = "CAPABILITY:java.concurrent.executors";
                InterviewQuestion question = new InterviewQuestion(
                        "generated-" + evaluations.get(), "请进一步说明队列满后的处理路径？",
                        QuestionKind.DYNAMIC_FOLLOW_UP, QuestionTrigger.FILL_REQUIRED_GAP,
                        session.currentTopic().definition().topicId(), decision.difficultyAfter(),
                        List.of(ref), List.of(ref));
                var criterion = new QuestionAssessmentPlanDraft.CriterionDraft(
                        "说明队列满后的处理路径", "java.concurrent.executors",
                        SafeFocusDimension.FAILURE_MODE);
                return new GeneratedQuestionResult(new QuestionBundleDraft(question,
                        new QuestionAssessmentPlanDraft(List.of(criterion), List.of())));
            }
        };
        SingleTurnEvalDatasetV2 dataset = new SingleTurnEvalDatasetV2(
                "2.0", "DRAFT", "2.0", null, null, List.of(), List.of(evalCase()));
        var budget = new BudgetedModelGateway.BudgetSnapshot(
                new BigDecimal("4.99"), BigDecimal.ZERO, 0, 0);
        List<SingleTurnEvalRunV2> progress = new java.util.ArrayList<>();

        SingleTurnEvalRunV2 run = new SingleTurnModelEvaluationRunnerV2(gateway, CLOCK).run(
                dataset,
                new SingleTurnModelEvaluationRunnerV2.RunConfig(
                        "run-v2", "a".repeat(64), "SCRIPTED", "offline",
                        "scripted", "config-v2", List.of("evaluation-v2", "question-v2"), 3),
                budget, () -> budget, progress::add);

        assertThat(run.results()).hasSize(3).allSatisfy(result -> {
            assertThat(result.structuralSuccess()).isTrue();
            assertThat(result.factComparison().fullyMatched()).isTrue();
            assertThat(result.deterministicDecisionMatched()).isTrue();
            assertThat(result.questionPurpose()).isEqualTo(QuestionPurpose.FILL_REQUIRED_GAP);
            assertThat(result.semanticReview().status()).isEqualTo(SingleTurnEvalRunV2.ReviewStatus.PENDING);
        });
        assertThat(run.results().getFirst().automaticRetriesUsed()).isEqualTo(1);
        assertThat(progress).extracting(item -> item.metrics().completedRuns())
                .containsExactly(1, 2, 3);
        assertThat(run.metrics().factFieldAccuracy()).isEqualByComparingTo("1.0000");
        assertThat(run.metrics().deterministicDecisionMatchRate()).isEqualByComparingTo("1.0000");
        assertThat(run.metrics().degenerateAlwaysSwitch()).isFalse();
        assertThat(run.metrics().factThresholdPassed()).isTrue();
        assertThat(run.metrics().purposeThresholdPassed()).isNull();
    }

    @Test
    void evaluationOnlyDiagnosticSkipsQuestionGenerationAndMarksItsExecutionMode() {
        AtomicInteger questionCalls = new AtomicInteger();
        TurnProcessingGateway gateway = new TurnProcessingGateway() {
            @Override
            public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session,
                                             InterviewAnswer answer, QuestionAssessmentPlan assessmentPlan) {
                return new EvaluationResult(partialEvaluation());
            }

            @Override
            public GeneratedQuestionResult generateQuestion(TurnProcessingContext context, InterviewSession session,
                                                            FinalActionDecision decision, SafeFollowUpCue safeCue) {
                questionCalls.incrementAndGet();
                throw new AssertionError("evaluation-only diagnostic must not generate a question");
            }
        };
        SingleTurnEvalDatasetV2 dataset = new SingleTurnEvalDatasetV2(
                "2.0", "DRAFT", "2.0", null, null, List.of(), List.of(evalCase()));
        var budget = new BudgetedModelGateway.BudgetSnapshot(new BigDecimal("4.99"), BigDecimal.ZERO, 0, 0);

        SingleTurnEvalRunV2 run = new SingleTurnModelEvaluationRunnerV2(gateway, CLOCK).run(dataset,
                new SingleTurnModelEvaluationRunnerV2.RunConfig("evaluation-only", "a".repeat(64),
                        "SCRIPTED", "offline", "scripted", "config-v2",
                        List.of("evaluation-v2", "question-v2"), 1,
                        SingleTurnModelEvaluationRunnerV2.RunMode.DIAGNOSTIC_EVALUATION_ONLY),
                budget, () -> budget, ignored -> { });

        assertThat(questionCalls).hasValue(0);
        assertThat(run.executionMode()).isEqualTo("DIAGNOSTIC_EVALUATION_ONLY");
        assertThat(run.results()).hasSize(1).allSatisfy(result -> {
            assertThat(result.structuralSuccess()).isTrue();
            assertThat(result.hardRulesPassed()).isTrue();
            assertThat(result.generatedQuestion()).isNull();
            assertThat(result.failureStage()).isNull();
        });
    }

    @Test
    void realV2CaseThroughModelBackedGatewayNeverCopiesGoldenLabelsIntoPrompts() throws Exception {
        ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
        SingleTurnEvalDatasetV2 full = mapper.readValue(
                Path.of("eval/single-turn/cases.v2.json").toFile(), SingleTurnEvalDatasetV2.class);
        String goldenOnlySentinel = "GOLDEN_ONLY_9d65e4cb_5d4d_4eaf_bef0_7b095155017f";
        String privateCriterionSentinel = "PRIVATE_CRITERION_MVCC_49f6582e";
        String missingPointSentinel = "MISSING_POINT_MVCC_d0b28a45";
        String evaluationSentinel = "EVALUATION_MVCC_672a04a9";
        SingleTurnEvalDatasetV2.Case loaded = full.cases().getFirst();
        SingleTurnEvalDatasetV2.Criterion originalCriterion =
                loaded.assessmentPlan().requiredCriteria().getFirst();
        SingleTurnEvalDatasetV2.AssessmentPlan privatePlan = new SingleTurnEvalDatasetV2.AssessmentPlan(
                java.util.stream.Stream.concat(
                        java.util.stream.Stream.of(new SingleTurnEvalDatasetV2.Criterion(
                                originalCriterion.criterionId(), privateCriterionSentinel,
                                originalCriterion.capabilityId(), originalCriterion.safeFocusDimension())),
                        loaded.assessmentPlan().requiredCriteria().stream().skip(1)).toList(),
                loaded.assessmentPlan().optionalDepthPoints());
        SingleTurnEvalDatasetV2.Case first = new SingleTurnEvalDatasetV2.Case(
                loaded.caseId(), loaded.domain(), loaded.currentDifficulty(), loaded.question(), loaded.answer(),
                loaded.capabilityIds(), privatePlan, loaded.state(), loaded.expectedFacts(),
                loaded.expectedDecision(),
                java.util.stream.Stream.concat(loaded.reasonableQuestionDirections().stream(),
                        java.util.stream.Stream.of(goldenOnlySentinel, missingPointSentinel)).toList(),
                java.util.stream.Stream.concat(loaded.forbiddenDisclosure().stream(),
                        java.util.stream.Stream.of(goldenOnlySentinel)).toList());
        SingleTurnEvalDatasetV2 oneCase = new SingleTurnEvalDatasetV2(
                full.datasetVersion(), full.datasetStatus(), full.contractVersion(),
                full.goldenSetFrozenAt(), full.freezeApprovedBy(), full.changeLog(), List.of(first));
        List<ModelRequest> captured = new java.util.concurrent.CopyOnWriteArrayList<>();
        ModelGateway fakeModel = (request, deadline) -> {
            captured.add(request);
            String response = request.producerRole() == ProducerRole.ANSWER_EVALUATOR
                    ? capturedEvaluationResponse(request.operationId())
                    : capturedQuestionResponse(request.operationId(), first.capabilityIds().getFirst());
            return new ModelResponse(response, metadata(80, 40));
        };
        AtomicInteger ids = new AtomicInteger();
        TurnProcessingGateway gateway = new ModelBackedTurnProcessingGateway(
                fakeModel, new StructuredPromptTemplates(), new StructuredOutputProcessor(),
                ModelInvocationRecorder.NO_OP, prefix -> prefix + "-capture-" + ids.incrementAndGet());
        var budget = new BudgetedModelGateway.BudgetSnapshot(
                new BigDecimal("4.99"), BigDecimal.ZERO, 0, 0);

        SingleTurnEvalRunV2 run = new SingleTurnModelEvaluationRunnerV2(gateway, CLOCK).run(
                oneCase,
                new SingleTurnModelEvaluationRunnerV2.RunConfig(
                        "prompt-capture", "a".repeat(64), "FAKE", "offline", "fake-model",
                        "config-v2", List.of("evaluation-v2", "question-v2"), 3),
                budget, () -> budget, ignored -> { });

        assertThat(run.results()).hasSize(3).allMatch(SingleTurnEvalRunV2.CaseResult::structuralSuccess);
        assertThat(captured).hasSize(6).allSatisfy(request -> {
            assertThat(request.systemPrompt()).doesNotContain("expectedMissingPoints");
            assertThat(request.userPrompt()).doesNotContain("expectedMissingPoints", goldenOnlySentinel,
                    missingPointSentinel, evaluationSentinel);
        });
        assertThat(captured.stream().filter(request ->
                        request.producerRole() == ProducerRole.ANSWER_EVALUATOR).toList())
                .allSatisfy(request -> assertThat(request.userPrompt())
                        .contains(first.assessmentPlan().requiredCriteria().getFirst().description()));
        assertThat(captured.stream().filter(request ->
                        request.producerRole() == ProducerRole.QUESTION_GENERATOR).toList())
                .allSatisfy(request -> assertThat(request.userPrompt())
                        .doesNotContain(first.assessmentPlan().requiredCriteria().getFirst().description())
                        .doesNotContain(first.capabilityIds().getFirst(), privateCriterionSentinel,
                                missingPointSentinel, evaluationSentinel, goldenOnlySentinel)
                        .contains("\"questionPurpose\":\"CLARIFY_MEANING\"",
                                "\"safeFocusDimension\":null",
                                "\"candidateVisibleCurrentQuestion\":"));
        assertThat(captured.stream().filter(request ->
                        request.producerRole() == ProducerRole.QUESTION_GENERATOR).toList())
                .allSatisfy(request -> assertThat(request.inputRefs())
                        .isEmpty());
        assertThat(captured.stream().filter(request ->
                        request.producerRole() == ProducerRole.QUESTION_GENERATOR).toList())
                .allSatisfy(request -> assertThat(countOccurrences(request.userPrompt(), first.question()))
                        .isEqualTo(1));
    }

    @Test
    void v2SemanticReviewSeparatesQuestionQualityFromPurposeExecution() throws Exception {
        SingleTurnEvalRunV2.CaseResult result = new SingleTurnEvalRunV2.CaseResult(
                "ST2-001", 1, true, 0, partialEvaluation(),
                new SingleTurnEvalRunV2.FactComparison(
                        11, 11, true, true, true, true, true, true,
                        true, true, true, true, true),
                TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                QuestionPurpose.FILL_REQUIRED_GAP, true, true,
                "请说明并发路径？", List.of("并发路径"), List.of("直接答案"),
                SingleTurnEvalRunV2.SemanticReview.pending(), null, null, List.of());
        var budget = new BudgetedModelGateway.BudgetSnapshot(
                new BigDecimal("4.99"), new BigDecimal("0.01"), 100, 20);
        SingleTurnEvalRunV2 run = new SingleTurnEvalRunV2(
                "2.0", "run-review", "2.0", "a".repeat(64), null,
                "SCRIPTED", "offline", "scripted", "config", List.of("eval", "question"),
                "2.0", 3, "FORMAL", NOW, NOW, budget,
                SingleTurnEvalMetricsV2.calculate(1, List.of(result)), List.of(result));
        SemanticReviewFileV2 review = new SemanticReviewFileV2(
                "2.0", "run-review", SingleTurnEvalRunV2.ReviewStatus.USER_CONFIRMED,
                "repository-owner",
                List.of(new SemanticReviewFileV2.Entry(
                        "ST2-001", 1, true, false, false,
                        "question is relevant but does not fill the required gap")));

        SingleTurnEvalRunV2 merged = new SingleTurnSemanticReviewMergerV2().apply(run, review);
        EvaluationReportWriterV2 writer = new EvaluationReportWriterV2();
        Path directory = writer.startNew(temporaryDirectory, "run-review");
        writer.writeFinal(directory, merged);

        assertThat(merged.metrics().semanticThresholdPassed()).isTrue();
        assertThat(merged.metrics().purposeExecutedRate()).isEqualByComparingTo("0.0000");
        assertThat(merged.metrics().purposeThresholdPassed()).isFalse();
        assertThat(directory.resolve("details.v2.json")).exists();
        assertThat(directory.resolve("summary.v2.md")).exists();
        assertThat(directory.resolve("semantic-review.v2.template.json")).exists();
        assertThat(new com.interviewagent.model.contract.JsonContractSchemaValidator().validate(
                Path.of("eval/reports/single-turn-run.v2.schema.json"),
                directory.resolve("details.v2.json"))).isEmpty();
        assertThat(new com.interviewagent.model.contract.JsonContractSchemaValidator().validate(
                Path.of("eval/reports/semantic-review.v2.schema.json"),
                directory.resolve("semantic-review.v2.template.json"))).isEmpty();
    }

    private SingleTurnEvalDatasetV2.Case evalCase() {
        return new SingleTurnEvalDatasetV2.Case(
                "ST2-001", "JAVA", Difficulty.INTERMEDIATE,
                "线程池如何处理任务？", "核心线程先处理。",
                List.of("java.concurrent.executors"),
                new SingleTurnEvalDatasetV2.AssessmentPlan(
                        List.of(new SingleTurnEvalDatasetV2.Criterion(
                                "required-1", "队列和最大线程", "java.concurrent.executors",
                                SafeFocusDimension.MECHANISM)), List.of()),
                new SingleTurnEvalDatasetV2.State(
                        0, 1, 4, false, 0, "next-topic-2", Difficulty.INTERMEDIATE),
                new SingleTurnEvalDatasetV2.ExpectedFacts(
                        AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.MOSTLY_CORRECT,
                        Completeness.PARTIAL, AnswerDepth.SHALLOW, EvaluationConfidence.HIGH,
                        AnswerInterpretability.CLEAR, DifficultyFit.AT_LEVEL,
                        CoverageAssessment.INSUFFICIENT,
                        SingleTurnEvalDatasetV2.ClarificationExpectation.NONE,
                        SingleTurnEvalDatasetV2.MissingPointExpectation.AT_LEAST_ONE),
                new SingleTurnEvalDatasetV2.ExpectedDecision(
                        TopicDirective.CONTINUE_CURRENT, DifficultyDirective.KEEP,
                        QuestionPurpose.FILL_REQUIRED_GAP),
                List.of("追问完整执行路径"), List.of("不要直接给答案"));
    }

    private AnswerEvaluation partialEvaluation() {
        return new AnswerEvaluation(
                AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.MOSTLY_CORRECT,
                Completeness.PARTIAL, AnswerDepth.SHALLOW, EvaluationConfidence.HIGH,
                CoverageAssessment.INSUFFICIENT, List.of(),
                List.of(new EvaluationMissingPoint(
                        "missing-001", "队列和最大线程", "java.concurrent.executors", "required-1")),
                List.of(), List.of(), AnswerInterpretability.CLEAR,
                DifficultyFit.AT_LEVEL, List.of());
    }

    private ModelRequest request(int maxTokens) {
        return new ModelRequest(
                "op", ProducerRole.ANSWER_EVALUATOR, "2.0", "prompt-v2", "config-v2",
                "Return JSON only", "short input", maxTokens, 0, List.of());
    }

    private ModelInvocationMetadata metadata(int input, int output) {
        return new ModelInvocationMetadata(
                "FAKE", "offline", "host-v1", "model", "model",
                "config-v2", "prompt-v2", "2.0", "response-1", "stop",
                new ModelTokenUsage(input, output, input + output),
                NOW, NOW.plusMillis(5), 0, 200, null);
    }

    private String capturedEvaluationResponse(String operationId) {
        return """
                {"contractVersion":"2.0","operationId":"%s","evaluation":{
                  "answerStatus":"PARTIAL","relevance":"RELEVANT","correctness":"UNKNOWN",
                  "completeness":"UNKNOWN","depth":"UNKNOWN","confidence":"HIGH",
                  "interpretability":"AMBIGUOUS",
                  "evidence":[{"evidenceId":"evidence-1","quote":"地方","startOffset":6,"endOffset":8,
                    "supports":["RELEVANCE","INTERPRETABILITY"]}],
                  "missingRequiredPoints":[],"contradictions":[],
                  "clarificationNeeds":[{"clarificationNeedId":"clarify-1","evidenceRef":"evidence-1",
                    "unresolvedMeaning":"EVALUATION_MVCC_672a04a9","judgmentImpact":"BLOCKS_EVALUATION"}],
                  "difficultyFit":"UNKNOWN","coverageAssessment":"UNKNOWN"}}
                """.formatted(operationId);
    }

    private String capturedQuestionResponse(String operationId, String capabilityId) {
        return """
                {"questionText":"你说的‘地方’具体是指哪一类位置？",
                 "questionKind":"DYNAMIC_FOLLOW_UP","trigger":"CLARIFY",
                 "difficulty":"INTERMEDIATE",
                 "assessmentPlan":{"requiredCriteria":[{
                   "description":"说明候选人原话中位置一词的具体含义",
                   "safeFocusDimension":"DEFINITION"}],
                   "optionalDepthPoints":[]},"generationWarnings":[]}
                """;
    }

    private int countOccurrences(String value, String needle) {
        return (value.length() - value.replace(needle, "").length()) / needle.length();
    }
}

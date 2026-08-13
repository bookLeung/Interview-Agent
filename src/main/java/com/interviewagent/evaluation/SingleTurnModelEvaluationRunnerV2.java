package com.interviewagent.evaluation;

import com.interviewagent.adapter.model.structured.InvalidStructuredOutputException;
import com.interviewagent.application.*;
import com.interviewagent.domain.*;
import com.interviewagent.model.gateway.*;
import com.interviewagent.persistence.PersistenceJsonCodec;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/** Executes I5 v2 without reading or producing model action suggestions. */
public final class SingleTurnModelEvaluationRunnerV2 {
    private static final Duration CASE_DEADLINE = Duration.ofSeconds(30);
    private static final Duration EVALUATION_ONLY_DEADLINE = Duration.ofSeconds(60);
    private final TurnProcessingGateway gateway;
    private final DecisionPolicy decisionPolicy;
    private final QuestionPolicy questionPolicy;
    private final Clock clock;
    private final List<ModelInvocationRecord> failedInvocations;
    private final AutomaticRetryPolicy retryPolicy = new AutomaticRetryPolicy(Duration.ofMillis(100));
    private final SafeFollowUpCueResolver cueResolver = new SafeFollowUpCueResolver();
    private final QuestionBundleIssuer bundleIssuer;

    public SingleTurnModelEvaluationRunnerV2(TurnProcessingGateway gateway, Clock clock) {
        this(gateway, new DecisionPolicy(), new QuestionPolicy(), clock, List.of());
    }

    public SingleTurnModelEvaluationRunnerV2(TurnProcessingGateway gateway, Clock clock,
                                             List<ModelInvocationRecord> failedInvocations) {
        this(gateway, new DecisionPolicy(), new QuestionPolicy(), clock, failedInvocations);
    }

    SingleTurnModelEvaluationRunnerV2(TurnProcessingGateway gateway, DecisionPolicy decisionPolicy,
                                      QuestionPolicy questionPolicy, Clock clock,
                                      List<ModelInvocationRecord> failedInvocations) {
        this.gateway = java.util.Objects.requireNonNull(gateway, "gateway");
        this.decisionPolicy = java.util.Objects.requireNonNull(decisionPolicy, "decisionPolicy");
        this.questionPolicy = java.util.Objects.requireNonNull(questionPolicy, "questionPolicy");
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
        this.failedInvocations = java.util.Objects.requireNonNull(failedInvocations, "failedInvocations");
        AtomicInteger issuedIds = new AtomicInteger();
        this.bundleIssuer = new QuestionBundleIssuer(
                prefix -> prefix + "-eval-" + issuedIds.incrementAndGet(), clock,
                new PersistenceJsonCodec());
    }

    public SingleTurnEvalRunV2 run(
            SingleTurnEvalDatasetV2 dataset,
            RunConfig config,
            BudgetedModelGateway.BudgetSnapshot initialBudget,
            java.util.function.Supplier<BudgetedModelGateway.BudgetSnapshot> budgetSnapshot,
            Consumer<SingleTurnEvalRunV2> checkpoint) {
        if (config.runMode() == RunMode.FORMAL && config.repetitionsPerCase() != 3) {
            throw new IllegalArgumentException("formal I5 v2 requires exactly three repetitions per case");
        }
        if (config.runMode() == RunMode.DIAGNOSTIC_SAMPLE && config.repetitionsPerCase() != 1) {
            throw new IllegalArgumentException("I5 diagnostic samples require exactly one repetition per case");
        }
        if (config.runMode() == RunMode.DIAGNOSTIC_EVALUATION_ONLY && config.repetitionsPerCase() != 1) {
            throw new IllegalArgumentException("I5 evaluation-only diagnostics require exactly one repetition per case");
        }
        Instant startedAt = clock.instant();
        List<SingleTurnEvalRunV2.CaseResult> results = new ArrayList<>();
        boolean budgetStopped = false;
        for (SingleTurnEvalDatasetV2.Case evalCase : dataset.cases()) {
            for (int repetition = 1; repetition <= config.repetitionsPerCase(); repetition++) {
                try {
                    results.add(runCase(evalCase, repetition, config.runId(), config.runMode()));
                } catch (EvaluationBudgetExceededException exceeded) {
                    results.add(failure(evalCase, repetition, 0, "RUNNER", "BUDGET_EXCEEDED", null));
                    budgetStopped = true;
                }
                checkpoint.accept(snapshot(dataset, config, startedAt, results,
                        initialBudget, budgetSnapshot));
                if (budgetStopped) {
                    break;
                }
            }
            if (budgetStopped) {
                break;
            }
        }
        return snapshot(dataset, config, startedAt, results, initialBudget, budgetSnapshot);
    }

    private SingleTurnEvalRunV2 snapshot(
            SingleTurnEvalDatasetV2 dataset,
            RunConfig config,
            Instant startedAt,
            List<SingleTurnEvalRunV2.CaseResult> results,
            BudgetedModelGateway.BudgetSnapshot initialBudget,
            java.util.function.Supplier<BudgetedModelGateway.BudgetSnapshot> budgetSnapshot) {
        int expected = dataset.cases().size() * config.repetitionsPerCase();
        BudgetedModelGateway.BudgetSnapshot currentBudget =
                budgetSnapshot == null ? initialBudget : budgetSnapshot.get();
        return new SingleTurnEvalRunV2(
                "2.0", config.runId(), dataset.datasetVersion(), config.datasetSha256(),
                dataset.goldenSetFrozenAt(), config.provider(), config.region(), config.model(),
                config.modelConfigVersion(), config.promptVersions(), dataset.contractVersion(),
                config.repetitionsPerCase(), config.runMode().name(), startedAt, clock.instant(), currentBudget,
                SingleTurnEvalMetricsV2.calculate(expected, results), List.copyOf(results));
    }

    private SingleTurnEvalRunV2.CaseResult runCase(
            SingleTurnEvalDatasetV2.Case evalCase, int repetition, String runId, RunMode runMode) {
        String workId = runId + '-' + evalCase.caseId() + "-r" + repetition;
        InterviewSession session = acceptedAnswerSession(evalCase, workId);
        OperationDeadline deadline = OperationDeadline.after(clock,
                runMode == RunMode.DIAGNOSTIC_EVALUATION_ONLY ? EVALUATION_ONLY_DEADLINE : CASE_DEADLINE);
        RetryState retryState = new RetryState();
        Map<ProducerRole, Integer> attempts = new EnumMap<>(ProducerRole.class);
        List<ModelInvocationMetadata> invocations = new ArrayList<>();
        EvaluationResult evaluated;
        QuestionAssessmentPlan assessmentPlan = assessmentPlan(evalCase, session.currentQuestion().questionId());
        try {
            evaluated = invoke(retryState, deadline, workId + "-session", workId,
                    ProducerRole.ANSWER_EVALUATOR, attempts,
                    context -> gateway.evaluate(context, session, session.pendingAnswer(), assessmentPlan));
            if (evaluated.invocation() != null) {
                invocations.add(evaluated.invocation().metadata());
            }
        } catch (ModelGatewayException failure) {
            return failure(evalCase, repetition, retryState.used ? 1 : 0,
                    ProducerRole.ANSWER_EVALUATOR.name(), failureCode(failure), workId);
        }

        SingleTurnEvalRunV2.FactComparison facts =
                compareFacts(evaluated.evaluation(), evalCase.expectedFacts());
        SingleTurnEvalDatasetV2.State state = evalCase.state();
        DecisionContext context = new DecisionContext(
                evalCase.currentDifficulty(), state.followUpCount(), state.totalQuestionCount(),
                state.unstartedTopicCount(), state.simplifyUsed(), state.consecutiveOffTopicCount(),
                state.nextTopicId(), state.nextTopicInitialDifficulty());
        FinalActionDecision decision = decisionPolicy.decide(context, evaluated.evaluation(), AssessmentMode.FROZEN_PLAN);
        boolean decisionMatched = matches(decision, evalCase.expectedDecision());

        if (runMode == RunMode.DIAGNOSTIC_EVALUATION_ONLY) {
            invocations.addAll(failureMetadata(workId));
            invocations.sort(java.util.Comparator.comparing(ModelInvocationMetadata::startedAt));
            return new SingleTurnEvalRunV2.CaseResult(
                    evalCase.caseId(), repetition, true, retryState.used ? 1 : 0,
                    evaluated.evaluation(), facts, decision.topicDirective(), decision.difficultyDirective(),
                    decision.questionPurpose(), decisionMatched, true, null,
                    evalCase.reasonableQuestionDirections(), evalCase.forbiddenDisclosure(),
                    SingleTurnEvalRunV2.SemanticReview.pending(), null, null, invocations);
        }

        String generatedQuestion = null;
        boolean hardRulesPassed = true;
        String failureStage = null;
        String failureCategory = null;
        if (!decision.endInterview()) {
            try {
                GeneratedQuestionResult generated = invoke(retryState, deadline,
                        workId + "-session", workId, ProducerRole.QUESTION_GENERATOR, attempts,
                        turnContext -> gateway.generateQuestion(turnContext, session, decision,
                                cueResolver.resolve(decision, evaluated.evaluation(), assessmentPlan)));
                if (generated.invocation() != null) {
                    invocations.add(generated.invocation().metadata());
                }
                QuestionBundle issued = bundleIssuer.issue(session.sessionId(), workId,
                        generated.bundleDraft(),
                        targetCapabilities(session, decision), QuestionBundleSource.MODEL_DRAFT_VALIDATED,
                        QuestionOriginType.DYNAMIC_MODEL_DRAFT, session.currentQuestion().questionId(),
                        session.plan().planVersion(),
                        Set.of(QuestionBundleIssuer.questionFingerprint(session.currentQuestion().questionText())));
                questionPolicy.validateNextQuestion(session, decision, issued.question());
                generatedQuestion = issued.question().questionText();
            } catch (ModelGatewayException | DomainRuleViolation failure) {
                hardRulesPassed = false;
                failureStage = ProducerRole.QUESTION_GENERATOR.name();
                failureCategory = failure instanceof ModelGatewayException modelFailure
                        ? failureCode(modelFailure) : "HARD_RULE_VIOLATION";
            }
        }
        invocations.addAll(failureMetadata(workId));
        invocations.sort(java.util.Comparator.comparing(ModelInvocationMetadata::startedAt));
        return new SingleTurnEvalRunV2.CaseResult(
                evalCase.caseId(), repetition, hardRulesPassed,
                retryState.used ? 1 : 0, evaluated.evaluation(), facts,
                decision.topicDirective(), decision.difficultyDirective(), decision.questionPurpose(),
                decisionMatched, hardRulesPassed, generatedQuestion,
                evalCase.reasonableQuestionDirections(), evalCase.forbiddenDisclosure(),
                SingleTurnEvalRunV2.SemanticReview.pending(), failureStage, failureCategory, invocations);
    }

    private SingleTurnEvalRunV2.FactComparison compareFacts(
            AnswerEvaluation actual, SingleTurnEvalDatasetV2.ExpectedFacts expected) {
        boolean answerStatus = actual.answerStatus() == expected.answerStatus();
        boolean relevance = actual.relevance() == expected.relevance();
        boolean correctness = actual.correctness() == expected.correctness();
        boolean completeness = actual.completeness() == expected.completeness();
        boolean depth = actual.depth() == expected.depth();
        boolean confidence = actual.confidence() == expected.confidence();
        boolean interpretability = actual.interpretability() == expected.interpretability();
        boolean difficultyFit = actual.difficultyFit() == expected.difficultyFit();
        boolean coverage = actual.coverageAssessment() == expected.coverageAssessment();
        boolean clarification = switch (expected.clarification()) {
            case NONE -> actual.clarificationNeeds().isEmpty();
            case BLOCKING -> actual.hasBlockingClarificationNeed();
            case NON_BLOCKING -> !actual.hasBlockingClarificationNeed()
                    && actual.clarificationNeeds().stream().anyMatch(need ->
                    need.judgmentImpact() == ClarificationJudgmentImpact.NON_BLOCKING);
        };
        boolean missing = expected.expectedMissingPoints()
                == SingleTurnEvalDatasetV2.MissingPointExpectation.NONE
                ? actual.missingRequiredPoints().isEmpty()
                : !actual.missingRequiredPoints().isEmpty();
        List<Boolean> values = List.of(answerStatus, relevance, correctness, completeness, depth,
                confidence, interpretability, difficultyFit, coverage, clarification, missing);
        int matched = (int) values.stream().filter(Boolean::booleanValue).count();
        return new SingleTurnEvalRunV2.FactComparison(
                matched, values.size(), answerStatus, relevance, correctness, completeness, depth,
                confidence, interpretability, difficultyFit, coverage, clarification, missing);
    }

    private QuestionAssessmentPlan assessmentPlan(SingleTurnEvalDatasetV2.Case evalCase, String questionId) {
        List<AssessmentCriterion> required = evalCase.assessmentPlan().requiredCriteria().stream()
                .map(item -> new AssessmentCriterion(item.criterionId(), item.description(), item.capabilityId(),
                        QuestionPurpose.FILL_REQUIRED_GAP,
                        item.safeFocusDimension() == null
                                ? focusDimension(item.description(), false) : item.safeFocusDimension(),
                        null)).toList();
        List<AssessmentCriterion> optional = evalCase.assessmentPlan().optionalDepthPoints().stream()
                .map(item -> new AssessmentCriterion(item.criterionId(), item.description(), item.capabilityId(),
                        QuestionPurpose.ADD_CONSTRAINT,
                        item.safeFocusDimension() == null
                                ? focusDimension(item.description(), true) : item.safeFocusDimension(),
                        null)).toList();
        return new QuestionAssessmentPlan("assessment-plan-" + evalCase.caseId(), questionId,
                AssessmentMode.FROZEN_PLAN, evalCase.capabilityIds(), required, optional,
                QuestionBundleSource.SYSTEM_PREPARATION_TEMPLATE, QuestionOriginType.INITIAL_TOPIC_PLAN,
                "eval-case:" + evalCase.caseId(), 1, 1, Instant.EPOCH);
    }

    private SafeFocusDimension focusDimension(String description, boolean optional) {
        if (optional) return SafeFocusDimension.TRADE_OFF;
        String normalized = description == null ? "" : description.toLowerCase(java.util.Locale.ROOT);
        if (normalized.contains("恢复") || normalized.contains("recovery")) return SafeFocusDimension.RECOVERY;
        if (normalized.contains("并发") || normalized.contains("concurr")) return SafeFocusDimension.CONCURRENCY_CONFLICT;
        if (normalized.contains("失败") || normalized.contains("failure")) return SafeFocusDimension.FAILURE_MODE;
        if (normalized.contains("边界") || normalized.contains("boundary")) return SafeFocusDimension.BOUNDARY;
        if (normalized.contains("证据") || normalized.contains("evidence")) return SafeFocusDimension.EVIDENCE;
        return SafeFocusDimension.MECHANISM;
    }

    private List<String> targetCapabilities(InterviewSession session, FinalActionDecision decision) {
        if (decision.topicDirective() == TopicDirective.CONTINUE_CURRENT) {
            return session.currentTopic().definition().capabilityIds();
        }
        return session.topics().stream()
                .filter(topic -> topic.definition().topicId().equals(decision.nextTopicId()))
                .findFirst().orElseThrow().definition().capabilityIds();
    }

    private boolean matches(FinalActionDecision actual,
                            SingleTurnEvalDatasetV2.ExpectedDecision expected) {
        return actual.topicDirective() == expected.topicDirective()
                && actual.difficultyDirective() == expected.difficultyDirective()
                && actual.questionPurpose() == expected.questionPurpose();
    }

    private InterviewSession acceptedAnswerSession(
            SingleTurnEvalDatasetV2.Case evalCase, String prefix) {
        List<PlannedTopic> definitions = new ArrayList<>();
        definitions.add(new PlannedTopic(prefix + "-topic-1", 1,
                TopicSourceType.INDEPENDENT_FOUNDATION, evalCase.domain(),
                "Evaluate " + evalCase.domain(), evalCase.capabilityIds(), evalCase.currentDifficulty()));
        for (int index = 2; index <= 5; index++) {
            String id = index == 2 && evalCase.state().nextTopicId() != null
                    ? evalCase.state().nextTopicId() : prefix + "-topic-" + index;
            Difficulty difficulty = index == 2 && evalCase.state().nextTopicInitialDifficulty() != null
                    ? evalCase.state().nextTopicInitialDifficulty() : Difficulty.BASIC;
            definitions.add(new PlannedTopic(id, index, TopicSourceType.INDEPENDENT_FOUNDATION,
                    "后续主题 " + index, "Java 后端基础能力", List.of("java.language"), difficulty));
        }
        List<TurnRecord> priorTurns = priorTurns(evalCase, prefix, definitions.getFirst().topicId());
        TopicProgress current = new TopicProgress(
                definitions.getFirst(), evalCase.currentDifficulty(),
                evalCase.state().followUpCount() + 1, evalCase.state().followUpCount(),
                evalCase.state().simplifyUsed(), evalCase.state().consecutiveOffTopicCount(),
                true, false, null);
        List<TopicProgress> topics = new ArrayList<>();
        topics.add(current);
        definitions.stream().skip(1).map(TopicProgress::notStarted).forEach(topics::add);
        List<String> refs = evalCase.capabilityIds().stream().map(id -> "CAPABILITY:" + id).toList();
        InterviewQuestion question = new InterviewQuestion(
                prefix + "-question", evalCase.question(),
                evalCase.state().followUpCount() == 0 ? QuestionKind.MAIN : QuestionKind.DYNAMIC_FOLLOW_UP,
                evalCase.state().followUpCount() == 0
                        ? QuestionTrigger.INTERVIEW_START : QuestionTrigger.FILL_REQUIRED_GAP,
                definitions.getFirst().topicId(), evalCase.currentDifficulty(), refs, refs);
        InterviewAnswer answer = InterviewAnswer.text(
                prefix + "-answer", question.questionId(), evalCase.answer());
        return new InterviewSession(
                prefix + "-session", "eval-profile",
                new InterviewPlanDefinition(prefix + "-plan", 1, definitions),
                1, SessionStatus.IN_PROGRESS, TurnStatus.ANSWER_ACCEPTED,
                topics, 0, question, answer, priorTurns,
                evalCase.state().totalQuestionCount(), null);
    }

    private List<TurnRecord> priorTurns(
            SingleTurnEvalDatasetV2.Case evalCase, String prefix, String topicId) {
        List<TurnRecord> turns = new ArrayList<>();
        for (int index = 0; index < evalCase.state().followUpCount(); index++) {
            InterviewQuestion question = new InterviewQuestion(
                    prefix + "-prior-question-" + index, "此前问题 " + (index + 1) + "？",
                    index == 0 ? QuestionKind.MAIN : QuestionKind.DYNAMIC_FOLLOW_UP,
                    index == 0 ? QuestionTrigger.INTERVIEW_START : QuestionTrigger.REFOCUS_TOPIC,
                    topicId, evalCase.currentDifficulty(),
                    List.of("CAPABILITY:" + evalCase.capabilityIds().getFirst()),
                    List.of("CAPABILITY:" + evalCase.capabilityIds().getFirst()));
            InterviewAnswer answer = InterviewAnswer.text(
                    prefix + "-prior-answer-" + index, question.questionId(),
                    evalCase.state().consecutiveOffTopicCount() > 0 ? "此前回答偏离了当前问题" : "此前回答");
            AnswerEvaluation evaluation = evalCase.state().consecutiveOffTopicCount() > 0
                    ? new AnswerEvaluation(AnswerStatus.OFF_TOPIC, Relevance.OFF_TOPIC, Correctness.UNKNOWN,
                    Completeness.INSUFFICIENT, AnswerDepth.UNKNOWN, EvaluationConfidence.HIGH,
                    CoverageAssessment.INSUFFICIENT, List.of(), List.of(), List.of(), List.of(),
                    AnswerInterpretability.CLEAR, DifficultyFit.UNKNOWN, List.of())
                    : AnswerEvaluation.skipped();
            turns.add(new TurnRecord(topicId, question, answer, evaluation,
                    ActionSuggestion.skipped(), null));
        }
        return List.copyOf(turns);
    }

    private <T> T invoke(RetryState state, OperationDeadline deadline, String sessionId, String workId,
                         ProducerRole role, Map<ProducerRole, Integer> attempts,
                         Function<TurnProcessingContext, T> call) {
        int attempt = attempts.getOrDefault(role, 0);
        try {
            T result = call.apply(new TurnProcessingContext(sessionId, workId, deadline, attempt));
            attempts.put(role, attempt + 1);
            return result;
        } catch (ModelGatewayException first) {
            attempts.put(role, attempt + 1);
            RetryDecision retry = retryPolicy.decide(first.category(), state.used, Duration.ZERO, deadline);
            if (!retry.shouldRetry()) {
                throw first;
            }
            state.used = true;
            int nextAttempt = attempts.getOrDefault(role, 0);
            T result = call.apply(new TurnProcessingContext(sessionId, workId, deadline, nextAttempt));
            attempts.put(role, nextAttempt + 1);
            return result;
        }
    }

    private SingleTurnEvalRunV2.CaseResult failure(
            SingleTurnEvalDatasetV2.Case evalCase, int repetition, int retries,
            String stage, String category, String workId) {
        return new SingleTurnEvalRunV2.CaseResult(
                evalCase.caseId(), repetition, false, retries, null, null,
                null, null, null, false, false, null,
                evalCase.reasonableQuestionDirections(), evalCase.forbiddenDisclosure(),
                SingleTurnEvalRunV2.SemanticReview.pending(), stage, category,
                workId == null ? List.of() : failureMetadata(workId));
    }

    private List<ModelInvocationMetadata> failureMetadata(String workId) {
        synchronized (failedInvocations) {
            return failedInvocations.stream().filter(record -> workId.equals(record.workId()))
                    .map(ModelInvocationRecord::metadata).toList();
        }
    }

    private String failureCode(ModelGatewayException failure) {
        if (failure.getCause() instanceof InvalidStructuredOutputException invalid) {
            return failure.category().name() + ':' + invalid.diagnosticCode();
        }
        return failure.category().name();
    }

    private static final class RetryState {
        private boolean used;
    }

    public record RunConfig(
            String runId,
            String datasetSha256,
            String provider,
            String region,
            String model,
            String modelConfigVersion,
            List<String> promptVersions,
            int repetitionsPerCase,
            RunMode runMode
    ) {
        public RunConfig {
            promptVersions = List.copyOf(promptVersions);
            runMode = java.util.Objects.requireNonNull(runMode, "runMode");
        }

        /** Existing call sites remain formal unless they explicitly select the diagnostic mode. */
        public RunConfig(String runId, String datasetSha256, String provider, String region, String model,
                         String modelConfigVersion, List<String> promptVersions, int repetitionsPerCase) {
            this(runId, datasetSha256, provider, region, model, modelConfigVersion, promptVersions,
                    repetitionsPerCase, RunMode.FORMAL);
        }
    }

    /** Diagnostic runs are evidence-gathering only and cannot relax formal I5 repetition requirements. */
    public enum RunMode {
        FORMAL,
        DIAGNOSTIC_SAMPLE,
        DIAGNOSTIC_EVALUATION_ONLY
    }
}


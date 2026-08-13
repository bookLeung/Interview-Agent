package com.interviewagent.adapter.model;

import com.interviewagent.adapter.model.structured.InvalidStructuredOutputException;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.application.*;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v2.EvaluationContract;
import com.interviewagent.model.contract.v2.QuestionContract;
import com.interviewagent.model.gateway.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Adapts the supplier-neutral ModelGateway to the I2 turn-processing port. */
public final class ModelBackedTurnProcessingGateway implements TurnProcessingGateway {
    private static final String CONTRACT_VERSION = "2.0";
    private static final String MODEL_CONFIG_VERSION = "qwen37-plus-nonthinking-json-v1";
    private static final List<String> FORBIDDEN_PHRASES = List.of(
            "正确答案", "标准答案", "你答得对", "你答错了", "内部评价", "评分结果");

    private final ModelGateway modelGateway;
    private final StructuredPromptTemplates prompts;
    private final StructuredOutputProcessor processor;
    private final ModelInvocationRecorder failureRecorder;
    private final IdentifierGenerator identifiers;
    private final String modelConfigVersion;

    public ModelBackedTurnProcessingGateway(ModelGateway modelGateway, StructuredPromptTemplates prompts,
                                            StructuredOutputProcessor processor,
                                            ModelInvocationRecorder failureRecorder,
                                            IdentifierGenerator identifiers) {
        this(modelGateway, prompts, processor, failureRecorder, identifiers, MODEL_CONFIG_VERSION);
    }

    /**
     * Allows an isolated real-provider evaluation to stamp its fixed configuration version into
     * supplier-neutral requests. The five-argument constructor remains the Bailian baseline.
     */
    public ModelBackedTurnProcessingGateway(ModelGateway modelGateway, StructuredPromptTemplates prompts,
                                            StructuredOutputProcessor processor,
                                            ModelInvocationRecorder failureRecorder,
                                            IdentifierGenerator identifiers,
                                            String modelConfigVersion) {
        this.modelGateway = modelGateway;
        this.prompts = prompts;
        this.processor = processor;
        this.failureRecorder = failureRecorder;
        this.identifiers = identifiers;
        if (modelConfigVersion == null || modelConfigVersion.isBlank()) {
            throw new IllegalArgumentException("modelConfigVersion must not be blank");
        }
        this.modelConfigVersion = modelConfigVersion;
    }

    @Override
    public EvaluationResult evaluate(TurnProcessingContext context,
                                     InterviewSession session,
                                     InterviewAnswer answer,
                                     QuestionAssessmentPlan assessmentPlan) {
        EvaluationContract.Input input = evaluationInput(session, answer, assessmentPlan);
        String operationId = context.workId();
        processor.validateEvaluationInput(operationId, input);
        List<ContractRef> evaluationRefs = List.of(topicRef(session.currentTopic()),
                questionRef(session.currentQuestion()), answerRef(answer),
                new ContractRef(ContractRef.RefType.ASSESSMENT_PLAN,
                        assessmentPlan.assessmentPlanId(), null));
        StructuredPromptTemplates.StructuredPrompt prompt = prompts.evaluation(operationId, input);
        ModelRequest request = new ModelRequest(operationId, ProducerRole.ANSWER_EVALUATOR, CONTRACT_VERSION,
                prompt.promptVersion(), modelConfigVersion, prompt.systemPrompt(), prompt.userPrompt(),
                1400, context.attemptIndex(), evaluationRefs);
        ModelResponse response = invoke(context, request);
        try {
            StructuredOutputProcessor.ValidatedEvaluation validated =
                    processor.processEvaluation(response.structuredContentJson(),
                            new StructuredOutputProcessor.EvaluationFactsValidationContext(
                                    operationId, evaluationRefs, answer.answerText(),
                                    Set.copyOf(session.currentTopic().definition().capabilityIds()),
                                    input.currentQuestion().requiredPointRefs().stream().collect(
                                            java.util.stream.Collectors.toUnmodifiableSet()),
                                    assessmentPlan.assessmentMode()));
            ModelInvocationRecord invocation = successRecord(context, request, response);
            return new EvaluationResult(validated.evaluation(), validated.evaluationContract(), invocation);
        } catch (InvalidStructuredOutputException exception) {
            ModelGatewayException failure = new ModelGatewayException(ModelErrorCategory.INVALID_MODEL_OUTPUT,
                    "model evaluation output failed contract validation", exception, response.metadata());
            failureRecorder.record(failureRecord(context, request, failure));
            throw failure;
        }
    }

    @Override
    public GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                                     InterviewSession session,
                                                     FinalActionDecision decision,
                                                     SafeFollowUpCue safeCue) {
        QuestionContract.Input input = questionInput(session, decision, safeCue);
        TopicProgress target = targetTopic(session, decision);
        String backendCapabilityRef = backendCapabilityRef(target, safeCue);
        List<ContractRef> inputRefs = List.of();
        Set<String> existingFingerprints = new java.util.HashSet<>();
        session.turns().forEach(turn -> existingFingerprints.add(
                StructuredOutputProcessor.questionFingerprint(turn.question().questionText())));
        existingFingerprints.add(StructuredOutputProcessor.questionFingerprint(
                session.currentQuestion().questionText()));
        StructuredPromptTemplates.StructuredPrompt prompt = prompts.question(context.workId(), inputRefs, input);
        ModelRequest request = new ModelRequest(context.workId(), ProducerRole.QUESTION_GENERATOR,
                CONTRACT_VERSION, prompt.promptVersion(), modelConfigVersion,
                prompt.systemPrompt(), prompt.userPrompt(), 800, context.attemptIndex(), inputRefs);
        ModelResponse response = invoke(context, request);
        try {
            StructuredOutputProcessor.ValidatedQuestion validated = processor.processQuestion(
                    response.structuredContentJson(), new StructuredOutputProcessor.QuestionValidationContext(
                            context.workId(), identifiers.nextId("question"), inputRefs, input,
                            target.definition().topicId(), backendCapabilityRef, existingFingerprints));
            return new GeneratedQuestionResult(validated.bundleDraft(), validated.questionContract(),
                    successRecord(context, request, response));
        } catch (InvalidStructuredOutputException exception) {
            ModelGatewayException failure = new ModelGatewayException(ModelErrorCategory.INVALID_MODEL_OUTPUT,
                    "model question output failed contract validation", exception, response.metadata());
            failureRecorder.record(failureRecord(context, request, failure));
            throw failure;
        }
    }

    @Override
    public String fixtureId() {
        return null;
    }

    private ModelResponse invoke(TurnProcessingContext context, ModelRequest request) {
        try {
            return modelGateway.invokeOnce(request, context.deadline());
        } catch (ModelGatewayException exception) {
            failureRecorder.record(failureRecord(context, request, exception));
            throw exception;
        }
    }

    private ModelInvocationRecord successRecord(TurnProcessingContext context, ModelRequest request,
                                                 ModelResponse response) {
        return new ModelInvocationRecord(identifiers.nextId("invocation"), context.sessionId(), context.workId(),
                request.producerRole(), response.metadata(), null, request.inputRefs());
    }

    private ModelInvocationRecord failureRecord(TurnProcessingContext context, ModelRequest request,
                                                 ModelGatewayException failure) {
        ModelInvocationMetadata metadata = failure.metadata().orElseThrow(
                () -> new IllegalStateException("classified model failure must include safe metadata"));
        return new ModelInvocationRecord(identifiers.nextId("invocation"), context.sessionId(), context.workId(),
                request.producerRole(), metadata, failure.category(), request.inputRefs());
    }

    private EvaluationContract.Input evaluationInput(InterviewSession session, InterviewAnswer answer,
                                                     QuestionAssessmentPlan assessmentPlan) {
        TopicProgress topic = session.currentTopic();
        InterviewQuestion question = session.currentQuestion();
        List<EvaluationContract.PriorTurn> priorTurns = session.turns().stream()
                .skip(Math.max(0, session.turns().size() - 2L))
                .map(turn -> new EvaluationContract.PriorTurn(turn.question().questionId(),
                        bounded(turn.question().questionText(), 300), turn.answer().answerId(),
                        bounded(turn.answer().answerText() == null ? "SKIPPED" : turn.answer().answerText(), 300),
                        bounded(turn.evaluation().answerStatus() + "/" + turn.evaluation().correctness(), 300)))
                .toList();
        List<EvaluationContract.CapabilityContext> capabilities = topic.definition().capabilityIds().stream()
                .map(id -> new EvaluationContract.CapabilityContext(id, id, "Java backend capability " + id))
                .toList();
        List<EvaluationContract.RequiredPointContext> requiredPoints = assessmentPlan.requiredCriteria().stream()
                .map(item -> new EvaluationContract.RequiredPointContext(item.criterionId(), item.description(),
                        item.capabilityRef())).toList();
        List<EvaluationContract.OptionalDepthPointContext> optionalPoints = assessmentPlan.optionalDepthPoints().stream()
                .map(item -> new EvaluationContract.OptionalDepthPointContext(item.criterionId(), item.description(),
                        item.capabilityRef())).toList();
        List<String> requiredPointRefs = requiredPoints.stream()
                .map(EvaluationContract.RequiredPointContext::requiredPointId).toList();
        return new EvaluationContract.Input(
                new EvaluationContract.TopicContext(topic.definition().topicId(), topic.definition().objective(),
                        topic.difficulty(), topic.definition().capabilityIds()),
                new EvaluationContract.QuestionContext(question.questionId(), question.questionText(),
                        question.questionKind(), question.trigger(), refs(question.focusRefs()), requiredPointRefs),
                new EvaluationContract.AnswerContext(answer.answerId(), AnswerStatus.NORMAL, answer.answerText()),
                priorTurns, List.of(), capabilities, requiredPoints, optionalPoints,
                assessmentPlan.assessmentMode(),
                topic.followUpCount(), topic.simplifyUsed());
    }

    private QuestionContract.Input questionInput(InterviewSession session, FinalActionDecision decision,
                                                 SafeFollowUpCue safeCue) {
        InterviewQuestion current = session.currentQuestion();
        if (current == null || current.questionText() == null || current.questionText().isBlank()) {
            throw new DomainRuleViolation("question generation requires the frozen candidate-visible current question");
        }
        List<String> history = session.turns().stream()
                .map(TurnRecord::question)
                .filter(question -> !question.questionId().equals(current.questionId()))
                .map(InterviewQuestion::questionText)
                .toList();
        return new QuestionContract.Input(
                decision.topicDirective(), decision.difficultyDirective(), decision.questionPurpose(),
                decision.difficultyBefore(), decision.difficultyAfter(), decision.reasonCode(),
                decision.closeCurrentTopic(), decision.endInterview(), safeCue.focusDimension(),
                current.questionText(), history,
                new QuestionContract.OutputPolicy("ZH-CN", 600, true, FORBIDDEN_PHRASES),
                decision.legacyAction());
    }

    private TopicProgress targetTopic(InterviewSession session, FinalActionDecision decision) {
        return decision.topicDirective() == TopicDirective.SWITCH_TOPIC
                ? session.topics().stream()
                .filter(topic -> topic.definition().topicId().equals(decision.nextTopicId())).findFirst()
                .orElseThrow(() -> new DomainRuleViolation("decided next topic is missing"))
                : session.currentTopic();
    }

    private String backendCapabilityRef(TopicProgress target, SafeFollowUpCue safeCue) {
        if (safeCue.capabilityRef() != null
                && target.definition().capabilityIds().contains(safeCue.capabilityRef())) {
            return safeCue.capabilityRef();
        }
        return target.definition().capabilityIds().stream().findFirst()
                .orElseThrow(() -> new DomainRuleViolation("target topic has no backend capability"));
    }

    private List<ContractRef> capabilityRefs(TopicProgress topic) {
        return topic.definition().capabilityIds().stream()
                .map(id -> new ContractRef(ContractRef.RefType.CAPABILITY, id, null)).toList();
    }

    private ContractRef topicRef(TopicProgress topic) {
        return new ContractRef(ContractRef.RefType.TOPIC, topic.definition().topicId(), null);
    }

    private ContractRef questionRef(InterviewQuestion question) {
        return new ContractRef(ContractRef.RefType.QUESTION, question.questionId(), null);
    }

    private ContractRef answerRef(InterviewAnswer answer) {
        return new ContractRef(ContractRef.RefType.ANSWER, answer.answerId(), null);
    }

    private List<ContractRef> refs(List<String> values) {
        return values.stream().map(this::ref).toList();
    }

    private ContractRef ref(String value) {
        int separator = value.indexOf(':');
        if (separator <= 0 || separator == value.length() - 1) {
            throw new DomainRuleViolation("invalid reference key: " + value);
        }
        return new ContractRef(ContractRef.RefType.valueOf(value.substring(0, separator)),
                value.substring(separator + 1), null);
    }

    private String bounded(String value, int maxLength) {
        return value.substring(0, Math.min(value.length(), maxLength));
    }
}

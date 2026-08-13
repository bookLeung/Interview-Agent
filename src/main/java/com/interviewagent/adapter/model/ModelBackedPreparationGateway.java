package com.interviewagent.adapter.model;

import com.interviewagent.adapter.model.structured.InvalidStructuredOutputException;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.application.IdentifierGenerator;
import com.interviewagent.application.preparation.PreparationProcessingContext;
import com.interviewagent.application.preparation.PreparationProcessingGateway;
import com.interviewagent.application.preparation.PreparationProcessingResult;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.domain.ProducerRole;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import com.interviewagent.model.gateway.ModelErrorCategory;
import com.interviewagent.model.gateway.ModelGateway;
import com.interviewagent.model.gateway.ModelGatewayException;
import com.interviewagent.model.gateway.ModelInvocationMetadata;
import com.interviewagent.model.gateway.ModelInvocationRecord;
import com.interviewagent.model.gateway.ModelInvocationRecorder;
import com.interviewagent.model.gateway.ModelRequest;
import com.interviewagent.model.gateway.ModelResponse;

/** Adapts the supplier-neutral I3 gateway to the two I4 preparation operations. */
public final class ModelBackedPreparationGateway implements PreparationProcessingGateway {
    private static final String CONTRACT_VERSION = "1.0";
    private static final String MODEL_CONFIG_VERSION = "qwen37-plus-nonthinking-json-v1";
    private static final int RESUME_MAX_COMPLETION_TOKENS = 4_000;
    private static final int PLAN_MAX_COMPLETION_TOKENS = 3_000;

    private final ModelGateway modelGateway;
    private final StructuredPromptTemplates prompts;
    private final StructuredOutputProcessor processor;
    private final ModelInvocationRecorder failureRecorder;
    private final IdentifierGenerator identifiers;

    public ModelBackedPreparationGateway(ModelGateway modelGateway,
                                         StructuredPromptTemplates prompts,
                                         StructuredOutputProcessor processor,
                                         ModelInvocationRecorder failureRecorder,
                                         IdentifierGenerator identifiers) {
        this.modelGateway = modelGateway;
        this.prompts = prompts;
        this.processor = processor;
        this.failureRecorder = failureRecorder;
        this.identifiers = identifiers;
    }

    @Override
    public PreparationProcessingResult.ResumeParsed parseResume(
            PreparationProcessingContext context,
            ResumeContract.Input input,
            CapabilityCatalog capabilityCatalog) {
        StructuredPromptTemplates.StructuredPrompt prompt = prompts.resume(
                context.operationId(), input, capabilityCatalog, context.profileId(), context.profileVersion());
        ModelRequest request = request(context, ProducerRole.RESUME_PARSER, prompt,
                RESUME_MAX_COMPLETION_TOKENS);
        ModelResponse response = invoke(context, request);
        try {
            StructuredOutputProcessor.ValidatedResumeProfile validated = processor.processResumeProfile(
                    response.structuredContentJson(), new StructuredOutputProcessor.ResumeValidationContext(
                            context.operationId(), context.inputRefs(), input, capabilityCatalog,
                            context.profileId(), context.profileVersion()));
            return new PreparationProcessingResult.ResumeParsed(validated.contract(),
                    successRecord(context, request, response));
        } catch (InvalidStructuredOutputException exception) {
            throw invalidOutput(context, request, response,
                    "model resume output failed contract validation");
        }
    }

    @Override
    public PreparationProcessingResult.PlanGenerated generatePlan(
            PreparationProcessingContext context,
            PlanContract.Input input,
            ResumeContract.Profile validatedProfile,
            CapabilityCatalog capabilityCatalog) {
        StructuredPromptTemplates.StructuredPrompt prompt = prompts.plan(
                context.operationId(), input, validatedProfile, capabilityCatalog,
                context.planId(), context.planVersion(), context.topicIds());
        ModelRequest request = request(context, ProducerRole.PLANNER, prompt, PLAN_MAX_COMPLETION_TOKENS);
        ModelResponse response = invoke(context, request);
        try {
            StructuredOutputProcessor.ValidatedInterviewPlan validated = processor.processInterviewPlan(
                    response.structuredContentJson(), new StructuredOutputProcessor.PlanValidationContext(
                            context.operationId(), context.inputRefs(), input, validatedProfile, capabilityCatalog,
                            context.planId(), context.planVersion(), context.topicIds()));
            return new PreparationProcessingResult.PlanGenerated(validated.contract(), validated.domainPlan(),
                    successRecord(context, request, response));
        } catch (InvalidStructuredOutputException exception) {
            throw invalidOutput(context, request, response,
                    "model plan output failed contract validation");
        }
    }

    private ModelRequest request(PreparationProcessingContext context, ProducerRole role,
                                 StructuredPromptTemplates.StructuredPrompt prompt, int maxCompletionTokens) {
        return new ModelRequest(context.operationId(), role, CONTRACT_VERSION, prompt.promptVersion(),
                MODEL_CONFIG_VERSION, prompt.systemPrompt(), prompt.userPrompt(), maxCompletionTokens,
                context.attemptIndex(), context.inputRefs());
    }

    private ModelResponse invoke(PreparationProcessingContext context, ModelRequest request) {
        try {
            return modelGateway.invokeOnce(request, context.deadline());
        } catch (ModelGatewayException exception) {
            failureRecorder.record(failureRecord(context, request, exception));
            throw exception;
        }
    }

    private ModelGatewayException invalidOutput(PreparationProcessingContext context, ModelRequest request,
                                                ModelResponse response, String safeMessage) {
        ModelGatewayException failure = new ModelGatewayException(ModelErrorCategory.INVALID_MODEL_OUTPUT,
                safeMessage, null, response.metadata());
        failureRecorder.record(failureRecord(context, request, failure));
        return failure;
    }

    private ModelInvocationRecord successRecord(PreparationProcessingContext context, ModelRequest request,
                                                 ModelResponse response) {
        return new ModelInvocationRecord(identifiers.nextId("invocation"), context.sessionId(),
                context.preparationWorkId(), request.producerRole(), response.metadata(), null,
                request.inputRefs());
    }

    private ModelInvocationRecord failureRecord(PreparationProcessingContext context, ModelRequest request,
                                                 ModelGatewayException failure) {
        ModelInvocationMetadata metadata = failure.metadata().orElseThrow(
                () -> new IllegalStateException("classified model failure must include safe metadata"));
        return new ModelInvocationRecord(identifiers.nextId("invocation"), context.sessionId(),
                context.preparationWorkId(), request.producerRole(), metadata, failure.category(),
                request.inputRefs());
    }
}

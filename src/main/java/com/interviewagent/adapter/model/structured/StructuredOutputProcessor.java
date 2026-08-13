package com.interviewagent.adapter.model.structured;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.interviewagent.application.InterviewContractMapper;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.domain.ActionSuggestion;
import com.interviewagent.domain.AnswerInterpretability;
import com.interviewagent.domain.AnswerEvaluation;
import com.interviewagent.domain.AnswerStatus;
import com.interviewagent.domain.AssessmentMode;
import com.interviewagent.domain.ClarificationJudgmentImpact;
import com.interviewagent.domain.Completeness;
import com.interviewagent.domain.ContractWarningCode;
import com.interviewagent.domain.Correctness;
import com.interviewagent.domain.Difficulty;
import com.interviewagent.domain.DifficultyDirective;
import com.interviewagent.domain.DifficultyFit;
import com.interviewagent.domain.DomainRuleViolation;
import com.interviewagent.domain.DynamicAction;
import com.interviewagent.domain.InterviewPlanDefinition;
import com.interviewagent.domain.InterviewQuestion;
import com.interviewagent.domain.QuestionBundleDraft;
import com.interviewagent.domain.LegacyActionMapper;
import com.interviewagent.domain.PlanPolicy;
import com.interviewagent.domain.ProducerRole;
import com.interviewagent.domain.QuestionPurpose;
import com.interviewagent.domain.QuestionKind;
import com.interviewagent.domain.QuestionTrigger;
import com.interviewagent.domain.Relevance;
import com.interviewagent.domain.TopicDirective;
import com.interviewagent.model.contract.JsonContractSchemaValidator;
import com.interviewagent.model.contract.v1.ActionContract;
import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v1.ContractReferenceValidator;
import com.interviewagent.model.contract.v1.ContractVersions;
import com.interviewagent.model.contract.v1.EvaluationContract;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import com.interviewagent.model.contract.v2.QuestionContract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Strict JSON -> v1 contract -> domain pipeline. No provider type crosses this boundary.
 */
public final class StructuredOutputProcessor {
    private final ObjectMapper mapper;
    private final JsonContractSchemaValidator schemaValidator;
    private final InterviewContractMapper contractMapper;
    private final ContractReferenceValidator referenceValidator;
    private final PlanPolicy planPolicy = new PlanPolicy();
    private final LegacyActionMapper legacyActionMapper = new LegacyActionMapper();
    private final Path contractDirectory;

    /** Loads the frozen v1 schemas from the application classpath. */
    public StructuredOutputProcessor() {
        this(new ObjectMapper(), new JsonContractSchemaValidator(), new InterviewContractMapper(),
                new ContractReferenceValidator(), null);
    }

    public StructuredOutputProcessor(Path contractDirectory) {
        this(new ObjectMapper(), new JsonContractSchemaValidator(), new InterviewContractMapper(),
                new ContractReferenceValidator(), contractDirectory);
    }

    StructuredOutputProcessor(ObjectMapper mapper, JsonContractSchemaValidator schemaValidator,
                              InterviewContractMapper contractMapper,
                              ContractReferenceValidator referenceValidator,
                              Path contractDirectory) {
        this.mapper = mapper.copy()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .setSerializationInclusion(JsonInclude.Include.NON_NULL);
        this.schemaValidator = schemaValidator;
        this.contractMapper = contractMapper;
        this.referenceValidator = referenceValidator;
        this.contractDirectory = contractDirectory;
    }

    public ValidatedResumeProfile processResumeProfile(String responseJson, ResumeValidationContext context) {
        JsonNode root = parseSingleObject(responseJson);
        List<String> errors = new ArrayList<>();
        validatePreparationWrapper(root, errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        ObjectNode resumeEnvelope = envelope(context.operationId(), context.inputRefs(),
                ProducerRole.RESUME_PARSER, root.path("result"), root.path("warnings"));
        validateSchema("resume-profile.schema.json", resumeEnvelope, "resume profile", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        ResumeContract.Profile profile = convert(root.path("result"), ResumeContract.Profile.class,
                "resume profile result", errors);
        if (profile != null) {
            if (!context.profileId().equals(profile.profileId())
                    || context.profileVersion() != profile.profileVersion()) {
                errors.add("resume profile id/version does not match the application allocation");
            }
            if (!context.input().capabilityCatalogVersion().equals(context.capabilityCatalog().catalogVersion())) {
                errors.add("resume input capability catalog version does not match the validation catalog");
            }
            errors.addAll(referenceValidator.validateResumeProfile(profile,
                    context.input().sanitizedResumeText(), context.capabilityCatalog()));
        }
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        ContractEnvelope<ResumeContract.Profile> contract = new ContractEnvelope<>(
                ContractVersions.V1, context.operationId(), context.inputRefs(), ProducerRole.RESUME_PARSER,
                profile, warnings(root.path("warnings")));
        return new ValidatedResumeProfile(contract);
    }

    public ValidatedInterviewPlan processInterviewPlan(String responseJson, PlanValidationContext context) {
        JsonNode root = parseSingleObject(responseJson);
        List<String> errors = new ArrayList<>();
        validatePreparationWrapper(root, errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        ObjectNode planEnvelope = envelope(context.operationId(), context.inputRefs(),
                ProducerRole.PLANNER, root.path("result"), root.path("warnings"));
        validateSchema("interview-plan.schema.json", planEnvelope, "interview plan", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        PlanContract.InterviewPlan plan = convert(root.path("result"), PlanContract.InterviewPlan.class,
                "interview plan result", errors);
        if (plan != null) {
            validateApplicationAllocatedPlanIds(plan, context, errors);
            validatePlanInput(context, errors);
            errors.addAll(referenceValidator.validatePlan(plan, context.validatedProfile(),
                    context.capabilityCatalog()));
            errors.addAll(validatePlanPolicy(plan, context));
        }
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        ContractEnvelope<PlanContract.InterviewPlan> contract = new ContractEnvelope<>(
                ContractVersions.V1, context.operationId(), context.inputRefs(), ProducerRole.PLANNER,
                plan, warnings(root.path("warnings")));
        InterviewPlanDefinition domainPlan = contractMapper.toDomain(plan);
        return new ValidatedInterviewPlan(contract, domainPlan);
    }

    private List<String> validatePlanPolicy(PlanContract.InterviewPlan plan, PlanValidationContext context) {
        ResumeContract.Profile profile = context.validatedProfile();
        Set<String> internships = profile.experiences().stream()
                .filter(experience -> experience.type() == com.interviewagent.domain.ExperienceType.INTERNSHIP)
                .map(ResumeContract.Experience::experienceId).collect(Collectors.toSet());
        Set<String> projects = profile.experiences().stream()
                .filter(experience -> experience.type() == com.interviewagent.domain.ExperienceType.PROJECT)
                .map(ResumeContract.Experience::experienceId).collect(Collectors.toSet());
        PlanPolicy.ResumeAnchors anchors = new PlanPolicy.ResumeAnchors(internships, projects,
                !profile.technologies().isEmpty(), !profile.followUpPoints().isEmpty());
        Map<String, Set<Difficulty>> difficulties = context.capabilityCatalog().nodes().stream()
                .collect(Collectors.toMap(CapabilityCatalog.CapabilityNode::id,
                        node -> Set.copyOf(node.allowedDifficulties()), (first, ignored) -> first));
        List<PlanPolicy.Topic> topics = plan.topics().stream().map(topic -> new PlanPolicy.Topic(
                topic.topicId(), topic.order(), topic.sourceType(), topic.sourceRefs().stream()
                .filter(ref -> ref.type() == ContractRef.RefType.EXPERIENCE
                        || ref.type() == ContractRef.RefType.CAPABILITY)
                .map(ref -> new PlanPolicy.SourceRef(
                        ref.type() == ContractRef.RefType.EXPERIENCE
                                ? PlanPolicy.SourceRefType.EXPERIENCE : PlanPolicy.SourceRefType.CAPABILITY,
                        ref.id())).toList(), topic.title(), topic.capabilityIds(), topic.initialDifficulty(),
                topic.priorityReasonCode(), topic.jdInfluenced(), topic.replacedTopicCandidateId())).toList();
        List<String> errors = new ArrayList<>(planPolicy.validate(topics, anchors, difficulties));
        if (context.input().sanitizedJdText() == null
                && plan.topics().stream().anyMatch(PlanContract.Topic::jdInfluenced)) {
            errors.add("plan cannot be JD-influenced when no JD was provided");
        }
        return List.copyOf(errors);
    }

    public ValidatedEvaluationAndSuggestion processEvaluationAndSuggestion(
            String responseJson, EvaluationValidationContext context) {
        JsonNode root = parseSingleObject(responseJson);
        List<String> errors = new ArrayList<>();
        validateSchema("evaluation-and-suggestion.schema.json", root, "physical response", errors);
        if (!errors.isEmpty()) {
            throw new InvalidStructuredOutputException(physicalResponseDiagnostic(root), errors);
        }
        if (!context.operationId().equals(root.path("operationId").textValue())) {
            errors.add("operationId does not match the current operation");
        }

        ObjectNode evaluationEnvelope = envelope(context.operationId(), context.evaluationInputRefs(),
                ProducerRole.ANSWER_EVALUATOR, root.path("evaluation"));
        ObjectNode suggestionEnvelope = envelope(context.operationId(), context.suggestionInputRefs(),
                ProducerRole.ACTION_ADVISOR, root.path("suggestion"));
        validateSchema("answer-evaluation.schema.json", evaluationEnvelope, "evaluation", errors);
        validateSchema("action-suggestion.schema.json", suggestionEnvelope, "suggestion", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }

        EvaluationContract.Evaluation evaluation = convert(root.path("evaluation"),
                EvaluationContract.Evaluation.class, "evaluation", errors);
        ActionContract.Suggestion suggestion = convert(root.path("suggestion"),
                ActionContract.Suggestion.class, "suggestion", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        validateEvaluation(evaluation, context, errors);
        validateSuggestion(suggestion, evaluation, context, errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        return new ValidatedEvaluationAndSuggestion(
                evaluation,
                suggestion,
                contractMapper.toDomain(evaluation),
                contractMapper.toDomain(suggestion)
        );
    }

    /** Validates the exact physical v2 request before any model invocation is allowed. */
    public void validateEvaluationInput(String operationId,
                                        com.interviewagent.model.contract.v2.EvaluationContract.Input input) {
        List<String> errors = new ArrayList<>();
        if (operationId == null || operationId.isBlank() || input == null) {
            throw invalid(List.of("evaluation input is incomplete"));
        }
        ObjectNode root = mapper.valueToTree(input);
        root.put("contractVersion", com.interviewagent.model.contract.v2.ContractVersions.V2);
        root.put("operationId", operationId);
        validateSchema("v2", "answer-evaluation-input.schema.json", root,
                "evaluation input", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
    }

    public ValidatedEvaluation processEvaluation(
            String responseJson, EvaluationFactsValidationContext context) {
        JsonNode root = parseSingleObject(responseJson);
        List<String> errors = new ArrayList<>();
        validateSchema("v2", "evaluation-response.schema.json", root, "physical response", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        if (!context.operationId().equals(root.path("operationId").textValue())) {
            errors.add("operationId does not match the current operation");
        }

        ObjectNode evaluationEnvelope = envelope(
                com.interviewagent.model.contract.v2.ContractVersions.V2,
                context.operationId(), context.inputRefs(), ProducerRole.ANSWER_EVALUATOR,
                root.path("evaluation"));
        validateSchema("v2", "answer-evaluation.schema.json", evaluationEnvelope, "evaluation", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }

        com.interviewagent.model.contract.v2.EvaluationContract.EvaluationFacts evaluation =
                convert(root.path("evaluation"),
                        com.interviewagent.model.contract.v2.EvaluationContract.EvaluationFacts.class,
                        "evaluation facts", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        validateEvaluationFacts(evaluation, context, errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        return new ValidatedEvaluation(evaluation, contractMapper.toDomain(evaluation));
    }

    public ValidatedQuestion processQuestion(String responseJson, QuestionValidationContext context) {
        JsonNode root = parseSingleObject(responseJson);
        List<String> errors = new ArrayList<>();
        ObjectNode questionEnvelope = envelope(
                com.interviewagent.model.contract.v2.ContractVersions.V2,
                context.operationId(), context.inputRefs(),
                ProducerRole.QUESTION_GENERATOR, root);
        validateSchema("v2", "generated-question.schema.json", questionEnvelope, "question", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        QuestionContract.GeneratedQuestion question = convert(root,
                QuestionContract.GeneratedQuestion.class, "question result", errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        validateQuestion(question, context, errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        return new ValidatedQuestion(question, contractMapper.toBundleDraft(
                context.questionId(), question, context.targetTopicId(), context.backendCapabilityRef()));
    }

    private JsonNode parseSingleObject(String responseJson) {
        if (responseJson == null || responseJson.isBlank()) {
            throw invalid(List.of("model response is empty"));
        }
        try {
            JsonNode node = mapper.readValue(responseJson, JsonNode.class);
            if (node == null || !node.isObject()) {
                throw invalid(List.of("model response must be one JSON object"));
            }
            return node;
        } catch (JsonProcessingException exception) {
            throw invalid(List.of("model response is not a single valid JSON object"));
        }
    }

    private String physicalResponseDiagnostic(JsonNode root) {
        Set<String> expected = Set.of("contractVersion", "operationId", "evaluation", "suggestion");
        Set<String> actual = new HashSet<>();
        root.fieldNames().forEachRemaining(actual::add);
        List<String> codes = new ArrayList<>();
        if (!actual.contains("contractVersion")) {
            codes.add("MISSING_CONTRACT_VERSION");
        }
        if (!actual.contains("operationId")) {
            codes.add("MISSING_OPERATION_ID");
        }
        if (!actual.contains("evaluation")) {
            codes.add("MISSING_EVALUATION");
        }
        if (!actual.contains("suggestion")) {
            codes.add("MISSING_SUGGESTION");
        }
        if (!expected.containsAll(actual)) {
            codes.add("EXTRA_TOP_LEVEL_FIELD");
        }
        if (actual.contains("contractVersion")) {
            if (!root.path("contractVersion").isTextual()) {
                codes.add("CONTRACT_VERSION_TYPE");
            } else if (!ContractVersions.V1.equals(root.path("contractVersion").textValue())) {
                codes.add("CONTRACT_VERSION_VALUE");
            }
        }
        if (actual.contains("operationId") && !root.path("operationId").isTextual()) {
            codes.add("OPERATION_ID_TYPE");
        }
        if (actual.contains("evaluation") && !root.path("evaluation").isObject()) {
            codes.add("EVALUATION_TYPE");
        }
        if (actual.contains("suggestion") && !root.path("suggestion").isObject()) {
            codes.add("SUGGESTION_TYPE");
        }
        return codes.isEmpty() ? "PHYSICAL_SCHEMA" : String.join("+", codes);
    }

    private ObjectNode envelope(String operationId, List<ContractRef> inputRefs, ProducerRole producerRole,
                                JsonNode result) {
        return envelope(operationId, inputRefs, producerRole, result, mapper.createArrayNode());
    }

    private ObjectNode envelope(String operationId, List<ContractRef> inputRefs, ProducerRole producerRole,
                                JsonNode result, JsonNode warnings) {
        return envelope(ContractVersions.V1, operationId, inputRefs, producerRole, result, warnings);
    }

    private ObjectNode envelope(String contractVersion, String operationId, List<ContractRef> inputRefs,
                                ProducerRole producerRole, JsonNode result) {
        return envelope(contractVersion, operationId, inputRefs, producerRole,
                result, mapper.createArrayNode());
    }

    private ObjectNode envelope(String contractVersion, String operationId, List<ContractRef> inputRefs,
                                ProducerRole producerRole, JsonNode result, JsonNode warnings) {
        ObjectNode envelope = mapper.createObjectNode();
        envelope.put("contractVersion", contractVersion);
        envelope.put("operationId", operationId);
        envelope.set("inputRefs", mapper.valueToTree(inputRefs));
        envelope.put("producerRole", producerRole.name());
        envelope.set("result", result);
        envelope.set("warnings", warnings);
        return envelope;
    }

    private void validatePreparationWrapper(JsonNode root, List<String> errors) {
        Set<String> fields = new HashSet<>();
        root.fieldNames().forEachRemaining(fields::add);
        if (!fields.equals(Set.of("result", "warnings"))) {
            errors.add("preparation response must contain exactly result and warnings");
        }
        if (!root.path("result").isObject()) {
            errors.add("preparation result must be an object");
        }
        if (!root.path("warnings").isArray()) {
            errors.add("preparation warnings must be an array");
        }
    }

    private List<ContractWarningCode> warnings(JsonNode node) {
        List<ContractWarningCode> values = new ArrayList<>();
        node.forEach(value -> values.add(ContractWarningCode.valueOf(value.textValue())));
        return List.copyOf(values);
    }

    private void validateApplicationAllocatedPlanIds(PlanContract.InterviewPlan plan,
                                                     PlanValidationContext context,
                                                     List<String> errors) {
        if (!context.planId().equals(plan.planId()) || context.planVersion() != plan.planVersion()) {
            errors.add("interview plan id/version does not match the application allocation");
        }
        if (plan.topics().size() == context.topicIds().size()) {
            for (int index = 0; index < plan.topics().size(); index++) {
                PlanContract.Topic topic = plan.topics().get(index);
                if (topic.order() != index + 1 || !context.topicIds().get(index).equals(topic.topicId())) {
                    errors.add("topic id does not match the application allocation at order " + (index + 1));
                }
            }
        }
    }

    private void validatePlanInput(PlanValidationContext context, List<String> errors) {
        PlanContract.Input input = context.input();
        ResumeContract.Profile profile = context.validatedProfile();
        CapabilityCatalog catalog = context.capabilityCatalog();
        ContractRef profileRef = input.resumeProfileRef();
        if (profileRef.type() != ContractRef.RefType.RESUME_PROFILE
                || !profile.profileId().equals(profileRef.id())
                || profileRef.version() == null || profile.profileVersion() != profileRef.version()) {
            errors.add("plan input resumeProfileRef does not resolve to the validated profile");
        }
        if (!catalog.catalogVersion().equals(input.capabilityCatalog().version())
                || !catalog.scope().equals(input.capabilityCatalog().scope())) {
            errors.add("plan input capability catalog identity does not match the validation catalog");
        }
        List<String> actualIds = catalog.nodes().stream().map(CapabilityCatalog.CapabilityNode::id).toList();
        if (input.capabilityCatalog().capabilityIds().size() != actualIds.size()
                || !new HashSet<>(input.capabilityCatalog().capabilityIds()).equals(new HashSet<>(actualIds))) {
            errors.add("plan input capability ids must exactly match the validation catalog");
        }
    }


    private void validateSchema(String schemaName, JsonNode value, String label, List<String> errors) {
        validateSchema("v1", schemaName, value, label, errors);
    }

    private void validateSchema(String version, String schemaName, JsonNode value,
                                String label, List<String> errors) {
        try {
            List<String> validationErrors = contractDirectory == null
                    ? schemaValidator.validateResource("contracts/" + version + "/" + schemaName, value)
                    : schemaValidator.validate(resolveContractPath(version, schemaName), value);
            validationErrors
                    .forEach(error -> errors.add(label + " schema: " + error));
        } catch (IOException exception) {
            throw new IllegalStateException("cannot load contract schema " + schemaName, exception);
        }
    }

    private Path resolveContractPath(String version, String schemaName) {
        if (contractDirectory.getFileName() != null
                && contractDirectory.getFileName().toString().equals(version)) {
            return contractDirectory.resolve(schemaName);
        }
        return contractDirectory.resolve(version).resolve(schemaName);
    }

    private <T> T convert(JsonNode node, Class<T> type, String label, List<String> errors) {
        try {
            return mapper.treeToValue(node, type);
        } catch (JsonProcessingException exception) {
            errors.add(label + " cannot be mapped to the v1 Java contract");
            return null;
        }
    }

    private void validateEvaluation(EvaluationContract.Evaluation evaluation,
                                    EvaluationValidationContext context, List<String> errors) {
        if (evaluation.answerStatus() == AnswerStatus.SKIPPED) {
            errors.add("SKIPPED evaluation must be application-constructed and cannot come from the model");
        }
        Set<String> evidenceIds = uniqueIds(evaluation.evidence(), EvaluationContract.AnswerEvidence::evidenceId,
                "answer evidence", errors);
        uniqueIds(evaluation.missingPoints(), EvaluationContract.MissingPoint::missingPointId,
                "missing point", errors);
        uniqueIds(evaluation.contradictions(), EvaluationContract.Contradiction::contradictionId,
                "contradiction", errors);
        uniqueIds(evaluation.clarificationNeeds(), EvaluationContract.ClarificationNeed::clarificationNeedId,
                "clarification need", errors);

        for (EvaluationContract.AnswerEvidence evidence : evaluation.evidence()) {
            if (evidence.startOffset() < 0 || evidence.endOffset() <= evidence.startOffset()
                    || evidence.endOffset() > context.answerText().length()) {
                errors.add("answer evidence offsets are out of bounds: " + evidence.evidenceId());
            } else if (!context.answerText().substring(evidence.startOffset(), evidence.endOffset())
                    .equals(evidence.quote())) {
                errors.add("answer evidence quote does not match answer text: " + evidence.evidenceId());
            }
        }
        for (EvaluationContract.MissingPoint missingPoint : evaluation.missingPoints()) {
            if (!context.capabilityIds().contains(missingPoint.capabilityId())) {
                errors.add("unknown capability reference from missing point: " + missingPoint.capabilityId());
            }
        }
        for (EvaluationContract.Contradiction contradiction : evaluation.contradictions()) {
            requireAllKnown(contradiction.answerEvidenceRefs(), evidenceIds,
                    "contradiction answer evidence", contradiction.contradictionId(), errors);
        }
        for (EvaluationContract.ClarificationNeed need : evaluation.clarificationNeeds()) {
            requireAllKnown(need.answerEvidenceRefs(), evidenceIds,
                    "clarification answer evidence", need.clarificationNeedId(), errors);
        }
    }

    private void validateEvaluationFacts(
            com.interviewagent.model.contract.v2.EvaluationContract.EvaluationFacts evaluation,
            EvaluationFactsValidationContext context,
            List<String> errors) {
        if (evaluation.answerStatus() == AnswerStatus.SKIPPED) {
            errors.add("SKIPPED evaluation must be application-constructed and cannot come from the model");
        }
        Set<String> evidenceIds = uniqueIds(
                evaluation.evidence(),
                com.interviewagent.model.contract.v2.EvaluationContract.AnswerEvidence::evidenceId,
                "answer evidence", errors);
        uniqueIds(evaluation.missingRequiredPoints(),
                com.interviewagent.model.contract.v2.EvaluationContract.MissingRequiredPoint::missingPointId,
                "missing required point", errors);
        uniqueIds(evaluation.contradictions(),
                com.interviewagent.model.contract.v2.EvaluationContract.Contradiction::contradictionId,
                "contradiction", errors);
        uniqueIds(evaluation.clarificationNeeds(),
                com.interviewagent.model.contract.v2.EvaluationContract.ClarificationNeed::clarificationNeedId,
                "clarification need", errors);

        for (com.interviewagent.model.contract.v2.EvaluationContract.AnswerEvidence evidence
                : evaluation.evidence()) {
            if (evidence.startOffset() < 0 || evidence.endOffset() <= evidence.startOffset()
                    || evidence.endOffset() > context.answerText().length()) {
                errors.add("answer evidence offsets are out of bounds: " + evidence.evidenceId());
            } else if (!context.answerText().substring(evidence.startOffset(), evidence.endOffset())
                    .equals(evidence.quote())) {
                errors.add("answer evidence quote does not match answer text: " + evidence.evidenceId());
            }
        }
        for (com.interviewagent.model.contract.v2.EvaluationContract.MissingRequiredPoint missing
                : evaluation.missingRequiredPoints()) {
            if (!context.requiredPointIds().contains(missing.requirementRef())) {
                errors.add("missing required point does not reference current-question scope: "
                        + missing.requirementRef());
            }
            if (missing.capabilityRef() != null
                    && !context.capabilityIds().contains(missing.capabilityRef())) {
                errors.add("unknown capability reference from missing required point: "
                        + missing.capabilityRef());
            }
        }
        if (context.assessmentMode() == AssessmentMode.LEGACY_UNPLANNED
                && !evaluation.missingRequiredPoints().isEmpty()) {
            errors.add("legacy unplanned evaluation cannot create missing required points");
        }
        for (com.interviewagent.model.contract.v2.EvaluationContract.Contradiction contradiction
                : evaluation.contradictions()) {
            requireAllKnown(contradiction.answerEvidenceRefs(), evidenceIds,
                    "contradiction answer evidence", contradiction.contradictionId(), errors);
        }
        for (com.interviewagent.model.contract.v2.EvaluationContract.ClarificationNeed need
                : evaluation.clarificationNeeds()) {
            if (!evidenceIds.contains(need.evidenceRef())) {
                errors.add("unknown clarification answer evidence for "
                        + need.clarificationNeedId() + ": " + need.evidenceRef());
            }
        }

        boolean blocking = evaluation.clarificationNeeds().stream()
                .anyMatch(need -> need.judgmentImpact() == ClarificationJudgmentImpact.BLOCKS_EVALUATION);
        if (evaluation.interpretability() == AnswerInterpretability.CLEAR && blocking) {
            errors.add("CLEAR interpretability cannot contain a BLOCKS_EVALUATION clarification need");
        }
        if (evaluation.interpretability() == AnswerInterpretability.AMBIGUOUS
                && evaluation.clarificationNeeds().isEmpty()) {
            errors.add("AMBIGUOUS interpretability requires a concrete clarification need");
        }
        if (evaluation.interpretability() == AnswerInterpretability.CONTRADICTORY
                && evaluation.contradictions().isEmpty()) {
            errors.add("CONTRADICTORY interpretability requires a contradiction");
        }
        if (blocking && (evaluation.correctness() != Correctness.UNKNOWN
                || evaluation.completeness() != Completeness.UNKNOWN)) {
            errors.add("BLOCKS_EVALUATION requires UNKNOWN correctness and completeness");
        }
        if (evaluation.completeness() == Completeness.COMPLETE
                && !evaluation.missingRequiredPoints().isEmpty()) {
            errors.add("COMPLETE evaluation cannot contain missing required points");
        }
        if (!evaluation.missingRequiredPoints().isEmpty()
                && evaluation.completeness() == Completeness.UNKNOWN && !blocking) {
            errors.add("non-blocking missing required points require an assessable completeness value");
        }
        if (evaluation.answerStatus() == AnswerStatus.OFF_TOPIC
                && evaluation.relevance() != Relevance.OFF_TOPIC) {
            errors.add("OFF_TOPIC answer status requires OFF_TOPIC relevance");
        }
        if (evaluation.answerStatus() == AnswerStatus.DO_NOT_KNOW
                && evaluation.interpretability() != AnswerInterpretability.CLEAR) {
            errors.add("DO_NOT_KNOW is a clear answer shape, not an ambiguity");
        }
        if (evaluation.difficultyFit() == DifficultyFit.NEEDS_PREREQUISITE_CHECK
                && evaluation.completeness() == Completeness.COMPLETE) {
            errors.add("a complete current-level answer cannot require a prerequisite check");
        }
    }

    private void validateSuggestion(ActionContract.Suggestion suggestion,
                                    EvaluationContract.Evaluation evaluation,
                                    EvaluationValidationContext context, List<String> errors) {
        Set<ReferenceKey> allowed = new HashSet<>();
        context.allowedSuggestionFocusRefs().stream().map(ReferenceKey::from).forEach(allowed::add);
        context.suggestionInputRefs().stream().map(ReferenceKey::from).forEach(allowed::add);
        evaluation.missingPoints().stream()
                .map(point -> new ReferenceKey(ContractRef.RefType.MISSING_POINT, point.missingPointId()))
                .forEach(allowed::add);
        evaluation.clarificationNeeds().stream()
                .map(point -> new ReferenceKey(ContractRef.RefType.CLARIFICATION_NEED, point.clarificationNeedId()))
                .forEach(allowed::add);
        for (ContractRef ref : suggestion.targetFocusRefs()) {
            if (!allowed.contains(ReferenceKey.from(ref))) {
                errors.add("unknown suggestion target reference: " + ref.type() + ":" + ref.id());
            }
        }
        if (suggestion.suggestedDifficulty() != null
                && Math.abs(suggestion.suggestedDifficulty().ordinal() - context.currentDifficulty().ordinal()) > 1) {
            errors.add("suggested difficulty must equal or be adjacent to current difficulty");
        }
    }

    private void validateQuestion(QuestionContract.GeneratedQuestion question,
                                  QuestionValidationContext context, List<String> errors) {
        QuestionContract.Input input = context.input();
        if (input.endInterview() || input.topicDirective() == TopicDirective.END_INTERVIEW) {
            errors.add("an end-interview decision cannot produce a question");
        }
        if (question.difficulty() != input.difficultyAfter()) {
            errors.add("question difficulty does not match final decision");
        }
        validateQuestionDirectiveCombination(input, errors);
        if (input.topicDirective() == TopicDirective.SWITCH_TOPIC) {
            if (question.questionKind() != QuestionKind.MAIN || question.trigger() != QuestionTrigger.SWITCH_TOPIC) {
                errors.add("SWITCH_TOPIC must produce a MAIN question with SWITCH_TOPIC trigger");
            }
        } else {
            if (question.questionKind() != QuestionKind.DYNAMIC_FOLLOW_UP
                    || !question.trigger().name().equals(input.legacyAction().name())) {
                errors.add("dynamic question kind/trigger must match the compatibility action");
            }
        }

        validateAssessmentPlanDraft(question, errors);

        String text = question.questionText();
        QuestionContract.OutputPolicy policy = input.outputPolicy();
        if (text.length() > policy.maxLength()) {
            errors.add("question exceeds output policy maxLength");
        }
        if (policy.singleQuestion() && text.chars().filter(character -> character == '?' || character == '？').count() > 1) {
            errors.add("question output contains more than one question");
        }
        if ("ZH-CN".equals(policy.language()) && text.codePoints().noneMatch(StructuredOutputProcessor::isHan)) {
            errors.add("question must contain simplified-Chinese question text");
        }
        for (String phrase : policy.forbiddenPhrases()) {
            if (text.contains(phrase)) {
                errors.add("question contains forbidden phrase: " + phrase);
            }
        }
        if (context.existingQuestionFingerprints().contains(questionFingerprint(text))) {
            errors.add("question duplicates an existing normalized question fingerprint");
        }
    }

    private void validateQuestionDirectiveCombination(QuestionContract.Input input, List<String> errors) {
        try {
            DynamicAction expectedLegacy = legacyActionMapper.map(
                    input.topicDirective(), input.difficultyDirective(), input.questionPurpose());
            if (input.legacyAction() != expectedLegacy) {
                errors.add("legacyAction does not match the three system decision dimensions");
            }
        } catch (DomainRuleViolation exception) {
            errors.add("invalid topic/difficulty/question-purpose combination");
        }
        if (input.topicDirective() == TopicDirective.CONTINUE_CURRENT) {
            int delta = input.difficultyAfter().ordinal() - input.difficultyBefore().ordinal();
            if (input.difficultyDirective() == DifficultyDirective.KEEP && delta != 0) {
                errors.add("KEEP must preserve difficulty");
            }
            if (input.difficultyDirective() == DifficultyDirective.LOWER && delta != -1) {
                errors.add("LOWER must reduce difficulty by exactly one level");
            }
            if (input.difficultyDirective() == DifficultyDirective.RAISE
                    && delta != 1
                    && !(input.difficultyBefore() == Difficulty.ADVANCED
                    && input.difficultyAfter() == Difficulty.ADVANCED)) {
                errors.add("RAISE must increase difficulty by one level or retain the ADVANCED ceiling");
            }
        }
        if (input.questionPurpose() == QuestionPurpose.CLARIFY_MEANING
                && input.safeFocusDimension() != null) {
            errors.add("clarification must not contain a knowledge focus");
        }
        if ((input.questionPurpose() == QuestionPurpose.FILL_REQUIRED_GAP
                || input.questionPurpose() == QuestionPurpose.ADD_CONSTRAINT
                || input.questionPurpose() == QuestionPurpose.CHECK_PREREQUISITE)
                && input.safeFocusDimension() == null) {
            errors.add("knowledge follow-up requires a safe focus dimension");
        }
        if (input.candidateVisibleCurrentQuestion() == null
                || input.candidateVisibleCurrentQuestion().isBlank()) {
            errors.add("candidate-visible current question is required");
        }
        if (input.alreadyPresentedQuestions().contains(input.candidateVisibleCurrentQuestion())) {
            errors.add("current question must not be duplicated in historical questions");
        }
    }

    private void validateAssessmentPlanDraft(QuestionContract.GeneratedQuestion question,
                                             List<String> errors) {
        if (question.assessmentPlan() == null || question.assessmentPlan().requiredCriteria() == null
                || question.assessmentPlan().requiredCriteria().isEmpty()
                || question.assessmentPlan().optionalDepthPoints() == null) {
            errors.add("question and non-empty assessment plan must be generated together");
            return;
        }
        List<QuestionContract.CriterionDraft> all = new ArrayList<>(question.assessmentPlan().requiredCriteria());
        all.addAll(question.assessmentPlan().optionalDepthPoints());
        Set<String> descriptions = new HashSet<>();
        Set<com.interviewagent.domain.SafeFocusDimension> requiredDimensions = new HashSet<>();
        if (question.assessmentPlan().requiredCriteria().size()
                > com.interviewagent.domain.SafeFocusDimension.values().length) {
            errors.add("required criteria exceed safe focus dimension capacity");
        }
        for (QuestionContract.CriterionDraft criterion : all) {
            if (criterion == null || criterion.description() == null || criterion.description().isBlank()
                    || criterion.safeFocusDimension() == null) {
                errors.add("assessment criterion is incomplete");
                continue;
            }
            if (!descriptions.add(criterion.description().strip().toLowerCase(Locale.ROOT))) {
                errors.add("assessment criterion descriptions must be unique");
            }
            if (question.assessmentPlan().requiredCriteria().contains(criterion)
                    && !requiredDimensions.add(criterion.safeFocusDimension())) {
                errors.add("required criteria must use globally unique focus dimensions");
            }
        }
    }

    public static String questionFingerprint(String questionText) {
        String normalized = questionText.toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{S}\\s]+", "");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static boolean isHan(int codePoint) {
        Character.UnicodeScript script = Character.UnicodeScript.of(codePoint);
        return script == Character.UnicodeScript.HAN;
    }

    private <T> Set<String> uniqueIds(List<T> values, Function<T, String> id,
                                      String label, List<String> errors) {
        Set<String> ids = new LinkedHashSet<>();
        for (T value : values) {
            String current = id.apply(value);
            if (!ids.add(current)) {
                errors.add("duplicate " + label + " id: " + current);
            }
        }
        return ids;
    }

    private void requireAllKnown(List<String> references, Set<String> known, String label,
                                 String owner, List<String> errors) {
        for (String reference : references) {
            if (!known.contains(reference)) {
                errors.add("unknown " + label + " reference " + reference + " from " + owner);
            }
        }
    }

    private InvalidStructuredOutputException invalid(List<String> errors) {
        return new InvalidStructuredOutputException(errors);
    }

    private record ReferenceKey(ContractRef.RefType type, String id) {
        private static ReferenceKey from(ContractRef ref) {
            return new ReferenceKey(ref.type(), ref.id());
        }
    }

    public record ResumeValidationContext(
            String operationId,
            List<ContractRef> inputRefs,
            ResumeContract.Input input,
            CapabilityCatalog capabilityCatalog,
            String profileId,
            int profileVersion
    ) {
        public ResumeValidationContext {
            requireText(operationId, "operationId");
            inputRefs = List.copyOf(inputRefs);
            if (inputRefs.isEmpty()) {
                throw new IllegalArgumentException("resume inputRefs must not be empty");
            }
            if (input == null || capabilityCatalog == null) {
                throw new IllegalArgumentException("resume input and capability catalog are required");
            }
            requireText(profileId, "profileId");
            if (profileVersion < 1) {
                throw new IllegalArgumentException("profileVersion must be positive");
            }
        }
    }

    public record PlanValidationContext(
            String operationId,
            List<ContractRef> inputRefs,
            PlanContract.Input input,
            ResumeContract.Profile validatedProfile,
            CapabilityCatalog capabilityCatalog,
            String planId,
            int planVersion,
            List<String> topicIds
    ) {
        public PlanValidationContext {
            requireText(operationId, "operationId");
            inputRefs = List.copyOf(inputRefs);
            if (inputRefs.isEmpty()) {
                throw new IllegalArgumentException("plan inputRefs must not be empty");
            }
            if (input == null || validatedProfile == null || capabilityCatalog == null) {
                throw new IllegalArgumentException("plan input, validated profile and capability catalog are required");
            }
            requireText(planId, "planId");
            if (planVersion < 1) {
                throw new IllegalArgumentException("planVersion must be positive");
            }
            topicIds = List.copyOf(topicIds);
            if (topicIds.size() != 5 || topicIds.stream().distinct().count() != topicIds.size()) {
                throw new IllegalArgumentException("exactly five distinct topicIds are required");
            }
        }
    }

    public record EvaluationValidationContext(
            String operationId,
            List<ContractRef> evaluationInputRefs,
            List<ContractRef> suggestionInputRefs,
            String answerText,
            Difficulty currentDifficulty,
            Set<String> capabilityIds,
            List<ContractRef> allowedSuggestionFocusRefs
    ) {
        public EvaluationValidationContext {
            requireText(operationId, "operationId");
            if (answerText == null) {
                throw new IllegalArgumentException("answerText is required");
            }
            if (currentDifficulty == null) {
                throw new IllegalArgumentException("currentDifficulty is required");
            }
            evaluationInputRefs = List.copyOf(evaluationInputRefs);
            suggestionInputRefs = List.copyOf(suggestionInputRefs);
            capabilityIds = Set.copyOf(capabilityIds);
            allowedSuggestionFocusRefs = List.copyOf(allowedSuggestionFocusRefs);
        }
    }

    public record EvaluationFactsValidationContext(
            String operationId,
            List<ContractRef> inputRefs,
            String answerText,
            Set<String> capabilityIds,
            Set<String> requiredPointIds,
            AssessmentMode assessmentMode
    ) {
        public EvaluationFactsValidationContext {
            requireText(operationId, "operationId");
            if (answerText == null) {
                throw new IllegalArgumentException("answerText is required");
            }
            inputRefs = List.copyOf(inputRefs);
            if (inputRefs.size() < 3) {
                throw new IllegalArgumentException("evaluation inputRefs must include topic, question, and answer");
            }
            capabilityIds = Set.copyOf(capabilityIds);
            requiredPointIds = Set.copyOf(requiredPointIds);
            if (capabilityIds.isEmpty()
                    || (assessmentMode == AssessmentMode.FROZEN_PLAN && requiredPointIds.isEmpty())) {
                throw new IllegalArgumentException("planned evaluation scope must include capabilities and required points");
            }
        }

        public EvaluationFactsValidationContext(String operationId, List<ContractRef> inputRefs,
                                                String answerText, Set<String> capabilityIds,
                                                Set<String> requiredPointIds) {
            this(operationId, inputRefs, answerText, capabilityIds, requiredPointIds, AssessmentMode.FROZEN_PLAN);
        }
    }

    public record QuestionValidationContext(
            String operationId,
            String questionId,
            List<ContractRef> inputRefs,
            QuestionContract.Input input,
            String targetTopicId,
            String backendCapabilityRef,
            Set<String> existingQuestionFingerprints
    ) {
        public QuestionValidationContext {
            requireText(operationId, "operationId");
            requireText(questionId, "questionId");
            inputRefs = List.copyOf(inputRefs);
            if (input == null) {
                throw new IllegalArgumentException("question input is required");
            }
            requireText(targetTopicId, "targetTopicId");
            requireText(backendCapabilityRef, "backendCapabilityRef");
            existingQuestionFingerprints = Set.copyOf(existingQuestionFingerprints);
        }
    }

    public record ValidatedEvaluationAndSuggestion(
            EvaluationContract.Evaluation evaluationContract,
            ActionContract.Suggestion suggestionContract,
            AnswerEvaluation evaluation,
            ActionSuggestion suggestion
    ) {
    }

    public record ValidatedEvaluation(
            com.interviewagent.model.contract.v2.EvaluationContract.EvaluationFacts evaluationContract,
            AnswerEvaluation evaluation
    ) {
    }

    public record ValidatedResumeProfile(ContractEnvelope<ResumeContract.Profile> contract) {
        public ValidatedResumeProfile {
            if (contract == null) {
                throw new IllegalArgumentException("resume profile contract is required");
            }
        }

        public ResumeContract.Profile profile() {
            return contract.result();
        }
    }

    public record ValidatedInterviewPlan(
            ContractEnvelope<PlanContract.InterviewPlan> contract,
            InterviewPlanDefinition domainPlan
    ) {
        public ValidatedInterviewPlan {
            if (contract == null || domainPlan == null) {
                throw new IllegalArgumentException("plan contract and domain plan are required");
            }
        }

        public PlanContract.InterviewPlan plan() {
            return contract.result();
        }
    }

    public record ValidatedQuestion(
            QuestionContract.GeneratedQuestion questionContract,
            QuestionBundleDraft bundleDraft
    ) {
        public InterviewQuestion question() {
            return bundleDraft.question();
        }
    }

    private static void requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " is required");
        }
    }
}


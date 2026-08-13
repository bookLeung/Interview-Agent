package com.interviewagent.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogValidator;
import com.interviewagent.domain.DynamicAction;
import com.interviewagent.domain.DifficultyDirective;
import com.interviewagent.domain.QuestionPurpose;
import com.interviewagent.domain.TopicDirective;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class EvaluationAssetValidator {
    private static final Set<String> DOMAINS = Set.of("JAVA", "SPRING", "MYSQL", "REDIS", "PROJECT_EXPERIENCE");
    private static final Set<String> REQUIRED_MULTI_TURN_COVERAGE = Set.of(
            "CONTINUOUS_FOLLOW_UP", "DIFFICULTY_INCREASE", "DIFFICULTY_DECREASE", "TOPIC_SWITCH");
    private final CapabilityCatalogValidator capabilityValidator = new CapabilityCatalogValidator();

    public List<String> validateSingleTurnDataset(JsonNode dataset, CapabilityCatalog catalog) {
        List<String> errors = new ArrayList<>();
        JsonNode cases = dataset.path("cases");
        if (cases.size() != 25) {
            errors.add("single-turn dataset must contain exactly 25 cases");
        }
        Set<String> ids = new HashSet<>();
        Map<String, Integer> domains = new java.util.HashMap<>();
        Map<DynamicAction, Integer> actions = new EnumMap<>(DynamicAction.class);
        for (JsonNode item : cases) {
            String id = item.path("caseId").asText();
            if (!ids.add(id)) {
                errors.add("duplicate single-turn case id: " + id);
            }
            domains.merge(item.path("domain").asText(), 1, Integer::sum);
            DynamicAction preferred = DynamicAction.valueOf(item.path("preferredAction").asText());
            actions.merge(preferred, 1, Integer::sum);
            Set<String> allowed = textSet(item.path("allowedActions"));
            Set<String> disallowed = textSet(item.path("disallowedActions"));
            if (!allowed.contains(preferred.name())) {
                errors.add(id + " preferredAction must be allowed");
            }
            Set<String> overlap = new HashSet<>(allowed);
            overlap.retainAll(disallowed);
            if (!overlap.isEmpty()) {
                errors.add(id + " allowed and disallowed actions overlap: " + overlap);
            }
            Set<String> capabilityIds = textSet(item.path("capabilityIds"));
            capabilityValidator.validateReferences(catalog, capabilityIds)
                    .forEach(error -> errors.add(id + " " + error));
        }
        for (String domain : DOMAINS) {
            if (domains.getOrDefault(domain, 0) != 5) {
                errors.add("domain must have exactly 5 cases: " + domain);
            }
        }
        for (DynamicAction action : DynamicAction.values()) {
            if (actions.getOrDefault(action, 0) != 5) {
                errors.add("preferred action must have exactly 5 cases: " + action);
            }
        }
        if ("DRAFT".equals(dataset.path("datasetStatus").asText())
                && (!dataset.path("goldenSetFrozenAt").isNull() || !dataset.path("freezeApprovedBy").isNull())) {
            errors.add("draft dataset cannot claim freeze approval");
        }
        return List.copyOf(errors);
    }

    public List<String> validateSingleTurnDatasetV2(JsonNode dataset, CapabilityCatalog catalog) {
        List<String> errors = new ArrayList<>();
        JsonNode cases = dataset.path("cases");
        if (cases.size() != 25) {
            errors.add("single-turn v2 dataset must contain exactly 25 cases");
        }
        Set<String> ids = new HashSet<>();
        Map<String, Integer> domains = new java.util.HashMap<>();
        Map<String, Integer> purposes = new java.util.HashMap<>();
        int switchDecisions = 0;
        for (JsonNode item : cases) {
            String id = item.path("caseId").asText();
            if (!ids.add(id)) {
                errors.add("duplicate single-turn v2 case id: " + id);
            }
            domains.merge(item.path("domain").asText(), 1, Integer::sum);
            JsonNode state = item.path("state");
            JsonNode decision = item.path("expectedDecision");
            String topic = decision.path("topicDirective").asText();
            String difficulty = decision.path("difficultyDirective").asText();
            String purpose = decision.path("questionPurpose").asText();
            purposes.merge(purpose, 1, Integer::sum);
            if ("SWITCH_TOPIC".equals(topic) || "END_INTERVIEW".equals(topic)) {
                switchDecisions++;
            }
            validateV2Combination(id, topic, difficulty, purpose, errors);
            int unstarted = state.path("unstartedTopicCount").asInt();
            boolean hasNext = !state.path("nextTopicId").isNull()
                    && !state.path("nextTopicInitialDifficulty").isNull();
            if ((unstarted > 0) != hasNext) {
                errors.add(id + " next-topic state is inconsistent with unstartedTopicCount");
            }
            if (state.path("followUpCount").asInt() >= 2
                    && "CONTINUE_CURRENT".equals(topic)) {
                errors.add(id + " cannot continue after the topic follow-up limit");
            }
            Set<String> capabilityIds = textSet(item.path("capabilityIds"));
            capabilityValidator.validateReferences(catalog, capabilityIds)
                    .forEach(error -> errors.add(id + " " + error));
            JsonNode assessmentPlan = item.path("assessmentPlan");
            Set<String> criterionIds = new HashSet<>();
            for (String group : List.of("requiredCriteria", "optionalDepthPoints")) {
                for (JsonNode criterion : assessmentPlan.path(group)) {
                    if (!criterionIds.add(criterion.path("criterionId").asText())) {
                        errors.add(id + " assessment criterion ids must be unique across required and optional");
                    }
                    if (!capabilityIds.contains(criterion.path("capabilityId").asText())) {
                        errors.add(id + " assessment criterion crosses case capability scope");
                    }
                }
            }
            if (assessmentPlan.path("requiredCriteria").isEmpty()) {
                errors.add(id + " assessment plan must contain a required criterion");
            }
            if (assessmentPlan.has("expectedMissingPoints")) {
                errors.add(id + " golden expectedMissingPoints must not enter assessmentPlan");
            }
        }
        for (String domain : DOMAINS) {
            if (domains.getOrDefault(domain, 0) != 5) {
                errors.add("v2 domain must have exactly 5 cases: " + domain);
            }
        }
        for (QuestionPurpose purpose : List.of(
                QuestionPurpose.CLARIFY_MEANING, QuestionPurpose.FILL_REQUIRED_GAP,
                QuestionPurpose.ADD_CONSTRAINT, QuestionPurpose.CHECK_PREREQUISITE,
                QuestionPurpose.REFOCUS_TOPIC)) {
            if (purposes.getOrDefault(purpose.name(), 0) == 0) {
                errors.add("v2 dataset must cover question purpose: " + purpose);
            }
        }
        if (switchDecisions == cases.size()) {
            errors.add("v2 dataset must reject the degenerate always-switch policy");
        }
        JsonNode repeatedOffTopic = findCase(cases, "ST2-009");
        if (repeatedOffTopic == null
                || repeatedOffTopic.path("state").path("consecutiveOffTopicCount").asInt() < 1
                || !"SWITCH_TOPIC".equals(repeatedOffTopic.path("expectedDecision")
                .path("topicDirective").asText())) {
            errors.add("ST2-009 must carry explicit repeated-off-topic state before switching");
        }
        JsonNode ownershipFirstTurn = findCase(cases, "ST2-021");
        if (ownershipFirstTurn == null
                || ownershipFirstTurn.path("state").path("followUpCount").asInt() != 0
                || !"FILL_REQUIRED_GAP".equals(ownershipFirstTurn.path("expectedDecision")
                .path("questionPurpose").asText())) {
            errors.add("ST2-021 must not assume unprovided prior ownership verification");
        }
        if ("DRAFT".equals(dataset.path("datasetStatus").asText())
                && (!dataset.path("goldenSetFrozenAt").isNull()
                || !dataset.path("freezeApprovedBy").isNull())) {
            errors.add("draft v2 dataset cannot claim freeze approval");
        }
        return List.copyOf(errors);
    }

    private void validateV2Combination(String id, String topicValue, String difficultyValue,
                                       String purposeValue, List<String> errors) {
        TopicDirective topic;
        DifficultyDirective difficulty;
        QuestionPurpose purpose;
        try {
            topic = TopicDirective.valueOf(topicValue);
            difficulty = DifficultyDirective.valueOf(difficultyValue);
            purpose = QuestionPurpose.valueOf(purposeValue);
        } catch (IllegalArgumentException exception) {
            errors.add(id + " contains an unknown v2 decision enum");
            return;
        }
        boolean legal = switch (topic) {
            case CONTINUE_CURRENT ->
                    (difficulty == DifficultyDirective.KEEP
                            && (purpose == QuestionPurpose.CLARIFY_MEANING
                            || purpose == QuestionPurpose.FILL_REQUIRED_GAP
                            || purpose == QuestionPurpose.REFOCUS_TOPIC))
                            || (difficulty == DifficultyDirective.RAISE
                            && purpose == QuestionPurpose.ADD_CONSTRAINT)
                            || (difficulty == DifficultyDirective.LOWER
                            && purpose == QuestionPurpose.CHECK_PREREQUISITE);
            case SWITCH_TOPIC -> difficulty == DifficultyDirective.FROM_NEXT_TOPIC_PLAN
                    && purpose == QuestionPurpose.NONE;
            case END_INTERVIEW -> difficulty == DifficultyDirective.NONE
                    && purpose == QuestionPurpose.NONE;
        };
        if (!legal) {
            errors.add(id + " contains an illegal orthogonal decision combination");
        }
    }

    private JsonNode findCase(JsonNode cases, String id) {
        for (JsonNode item : cases) {
            if (id.equals(item.path("caseId").asText())) {
                return item;
            }
        }
        return null;
    }

    public List<String> validateMultiTurnScripts(List<JsonNode> scripts) {
        List<String> errors = new ArrayList<>();
        if (scripts.size() != 3) {
            errors.add("exactly 3 multi-turn scripts are required");
        }
        Set<String> ids = new HashSet<>();
        Set<String> coverage = new HashSet<>();
        for (JsonNode script : scripts) {
            String scriptId = script.path("scriptId").asText();
            if (!ids.add(scriptId)) {
                errors.add("duplicate multi-turn script id: " + scriptId);
            }
            coverage.addAll(textSet(script.path("coverage")));
            int expectedStep = 1;
            int priorTopicOrder = 0;
            for (JsonNode step : script.path("steps")) {
                if (step.path("step").asInt() != expectedStep++) {
                    errors.add(scriptId + " step numbers must be continuous from 1");
                }
                int topicOrder = step.path("topicOrder").asInt();
                if (topicOrder < priorTopicOrder) {
                    errors.add(scriptId + " topic order cannot decrease");
                }
                priorTopicOrder = topicOrder;
                if (!textSet(step.path("expectedAllowedActions")).contains(step.path("preferredAction").asText())) {
                    errors.add(scriptId + " preferred action must be allowed at step " + step.path("step").asInt());
                }
            }
        }
        if (!coverage.containsAll(REQUIRED_MULTI_TURN_COVERAGE)) {
            errors.add("multi-turn scripts do not cover all required paths: " + REQUIRED_MULTI_TURN_COVERAGE);
        }
        return List.copyOf(errors);
    }

    private Set<String> textSet(JsonNode array) {
        Set<String> result = new HashSet<>();
        array.forEach(node -> result.add(node.asText()));
        return result;
    }
}

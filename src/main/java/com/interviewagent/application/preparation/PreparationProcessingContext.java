package com.interviewagent.application.preparation;

import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.gateway.OperationDeadline;

import java.util.List;
import java.util.Objects;

/**
 * Persisted preparation-work context supplied to one physical parser or planner attempt.
 * All durable output identifiers are allocated by the application before the model is called.
 */
public record PreparationProcessingContext(
        String sessionId,
        String preparationWorkId,
        OperationDeadline deadline,
        int attemptIndex,
        String profileId,
        int profileVersion,
        String planId,
        int planVersion,
        List<String> topicIds,
        List<ContractRef> inputRefs
) {
    public PreparationProcessingContext {
        sessionId = requireText(sessionId, "sessionId");
        preparationWorkId = requireText(preparationWorkId, "preparationWorkId");
        deadline = Objects.requireNonNull(deadline, "deadline");
        if (attemptIndex < 0) {
            throw new IllegalArgumentException("attemptIndex must not be negative");
        }
        profileId = requireText(profileId, "profileId");
        if (profileVersion < 1) {
            throw new IllegalArgumentException("profileVersion must be positive");
        }
        planId = requireText(planId, "planId");
        if (planVersion < 1) {
            throw new IllegalArgumentException("planVersion must be positive");
        }
        topicIds = List.copyOf(Objects.requireNonNull(topicIds, "topicIds"));
        if (topicIds.size() != 5 || topicIds.stream().anyMatch(value -> value == null || value.isBlank())
                || topicIds.stream().distinct().count() != topicIds.size()) {
            throw new IllegalArgumentException("exactly five distinct application-allocated topicIds are required");
        }
        inputRefs = List.copyOf(Objects.requireNonNull(inputRefs, "inputRefs"));
        if (inputRefs.isEmpty() || inputRefs.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("inputRefs must contain at least one reference");
        }
    }

    public String operationId() {
        return preparationWorkId;
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}

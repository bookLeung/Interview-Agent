package com.interviewagent.model.gateway;

import com.interviewagent.domain.ProducerRole;
import com.interviewagent.model.contract.v1.ContractRef;

import java.util.List;
import java.util.Objects;

/** A supplier-neutral structured-output request. */
public record ModelRequest(
        String operationId,
        ProducerRole producerRole,
        String contractVersion,
        String promptVersion,
        String modelConfigVersion,
        String systemPrompt,
        String userPrompt,
        int maxCompletionTokens,
        int attemptIndex,
        List<ContractRef> inputRefs
) {
    public ModelRequest {
        operationId = requireText(operationId, "operationId");
        producerRole = Objects.requireNonNull(producerRole, "producerRole");
        contractVersion = requireText(contractVersion, "contractVersion");
        promptVersion = requireText(promptVersion, "promptVersion");
        modelConfigVersion = requireText(modelConfigVersion, "modelConfigVersion");
        systemPrompt = requireText(systemPrompt, "systemPrompt");
        userPrompt = requireText(userPrompt, "userPrompt");
        if (!containsJsonKeyword(systemPrompt) && !containsJsonKeyword(userPrompt)) {
            throw new IllegalArgumentException("structured model prompt must contain the JSON keyword");
        }
        if (maxCompletionTokens <= 0) {
            throw new IllegalArgumentException("maxCompletionTokens must be positive");
        }
        if (attemptIndex < 0) {
            throw new IllegalArgumentException("attemptIndex must not be negative");
        }
        inputRefs = List.copyOf(Objects.requireNonNull(inputRefs, "inputRefs"));
        if (inputRefs.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("inputRefs must not contain null");
        }
    }

    @Override
    public String toString() {
        return "ModelRequest[operationId=" + operationId
                + ", producerRole=" + producerRole
                + ", contractVersion=" + contractVersion
                + ", promptVersion=" + promptVersion
                + ", modelConfigVersion=" + modelConfigVersion
                + ", systemPrompt=<redacted:" + systemPrompt.length() + " chars>"
                + ", userPrompt=<redacted:" + userPrompt.length() + " chars>"
                + ", maxCompletionTokens=" + maxCompletionTokens
                + ", attemptIndex=" + attemptIndex
                + ", inputRefCount=" + inputRefs.size() + ']';
    }

    private static boolean containsJsonKeyword(String value) {
        return value.toUpperCase(java.util.Locale.ROOT).contains("JSON");
    }

    private static String requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value;
    }
}

package com.interviewagent.model.gateway;

import java.util.Objects;

/** Raw structured content plus safe invocation metadata from one model attempt. */
public record ModelResponse(
        String structuredContentJson,
        ModelInvocationMetadata metadata
) {
    public ModelResponse {
        structuredContentJson = Objects.requireNonNull(structuredContentJson, "structuredContentJson");
        metadata = Objects.requireNonNull(metadata, "metadata");
    }

    @Override
    public String toString() {
        return "ModelResponse[structuredContentJson=<redacted:"
                + structuredContentJson.length() + " chars>, metadata=" + metadata + ']';
    }
}

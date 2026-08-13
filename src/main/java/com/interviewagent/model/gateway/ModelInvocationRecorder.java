package com.interviewagent.model.gateway;

@FunctionalInterface
public interface ModelInvocationRecorder {
    ModelInvocationRecorder NO_OP = record -> { };

    void record(ModelInvocationRecord record);
}

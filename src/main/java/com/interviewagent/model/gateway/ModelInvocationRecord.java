package com.interviewagent.model.gateway;

import com.interviewagent.domain.ProducerRole;
import com.interviewagent.model.contract.v1.ContractRef;

import java.util.List;

/** Safe append-only record for one physical model attempt. */
public record ModelInvocationRecord(
        String invocationId,
        String sessionId,
        String workId,
        ProducerRole producerRole,
        ModelInvocationMetadata metadata,
        ModelErrorCategory errorCategory,
        List<ContractRef> inputRefs
) {
    public ModelInvocationRecord {
        inputRefs = List.copyOf(inputRefs);
    }
}

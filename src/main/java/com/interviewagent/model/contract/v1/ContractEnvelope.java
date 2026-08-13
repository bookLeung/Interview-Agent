package com.interviewagent.model.contract.v1;

import com.interviewagent.domain.ContractWarningCode;
import com.interviewagent.domain.ProducerRole;

import java.util.List;

public record ContractEnvelope<T>(
        String contractVersion,
        String operationId,
        List<ContractRef> inputRefs,
        ProducerRole producerRole,
        T result,
        List<ContractWarningCode> warnings
) {
}

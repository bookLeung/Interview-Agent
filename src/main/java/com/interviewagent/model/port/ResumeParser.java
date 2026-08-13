package com.interviewagent.model.port;

import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.ResumeContract;

public interface ResumeParser {
    ContractEnvelope<ResumeContract.Profile> parse(ResumeContract.Input input);
}

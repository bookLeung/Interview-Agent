package com.interviewagent.model.port;

import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.QuestionContract;

public interface QuestionGenerator {
    ContractEnvelope<QuestionContract.GeneratedQuestion> generate(QuestionContract.Input input);
}

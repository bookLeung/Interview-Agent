package com.interviewagent.model.port;

import com.interviewagent.model.contract.v1.ActionContract;
import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.EvaluationContract;

public interface EvaluationAndSuggestionProvider {
    ContractEnvelope<ActionContract.EvaluationAndSuggestion> evaluateAndSuggest(EvaluationContract.Input input);
}

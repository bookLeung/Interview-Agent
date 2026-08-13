package com.interviewagent.model.port;

import com.interviewagent.model.contract.v2.EvaluationContract;

public interface AnswerEvaluationProvider {
    EvaluationContract.EvaluationFacts evaluate(EvaluationContract.Input input);
}

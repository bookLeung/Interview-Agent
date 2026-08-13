package com.interviewagent.application;

import com.interviewagent.domain.AnswerEvaluation;
import com.interviewagent.model.contract.v2.EvaluationContract;
import com.interviewagent.model.gateway.ModelInvocationRecord;

public record EvaluationResult(
        AnswerEvaluation evaluation,
        EvaluationContract.EvaluationFacts evaluationContract,
        ModelInvocationRecord invocation
) {
    public EvaluationResult(AnswerEvaluation evaluation) {
        this(evaluation, null, null);
    }

    static EvaluationResult fromLegacy(EvaluationAndSuggestionResult legacy) {
        if (legacy == null) {
            return null;
        }
        return new EvaluationResult(legacy.evaluation(), null, legacy.invocation());
    }
}

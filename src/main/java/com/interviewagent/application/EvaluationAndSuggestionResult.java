package com.interviewagent.application;

import com.interviewagent.domain.ActionSuggestion;
import com.interviewagent.domain.AnswerEvaluation;
import com.interviewagent.model.contract.v1.ActionContract;
import com.interviewagent.model.contract.v1.EvaluationContract;
import com.interviewagent.model.gateway.ModelInvocationRecord;

public record EvaluationAndSuggestionResult(
        AnswerEvaluation evaluation,
        ActionSuggestion suggestion,
        EvaluationContract.Evaluation evaluationContract,
        ActionContract.Suggestion suggestionContract,
        ModelInvocationRecord invocation
) {
    public EvaluationAndSuggestionResult(AnswerEvaluation evaluation, ActionSuggestion suggestion) {
        this(evaluation, suggestion, null, null, null);
    }

    public EvaluationAndSuggestionResult(AnswerEvaluation evaluation, ActionSuggestion suggestion,
                                         EvaluationContract.Evaluation evaluationContract,
                                         ActionContract.Suggestion suggestionContract) {
        this(evaluation, suggestion, evaluationContract, suggestionContract, null);
    }
}

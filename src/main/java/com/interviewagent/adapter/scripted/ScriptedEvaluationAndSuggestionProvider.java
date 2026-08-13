package com.interviewagent.adapter.scripted;

import com.interviewagent.model.contract.v1.ActionContract;
import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.EvaluationContract;
import com.interviewagent.model.port.EvaluationAndSuggestionProvider;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

public final class ScriptedEvaluationAndSuggestionProvider implements EvaluationAndSuggestionProvider {
    private final Deque<ContractEnvelope<ActionContract.EvaluationAndSuggestion>> outputs;

    public ScriptedEvaluationAndSuggestionProvider(
            List<ContractEnvelope<ActionContract.EvaluationAndSuggestion>> outputs) {
        this.outputs = new ArrayDeque<>(outputs);
    }

    @Override
    public synchronized ContractEnvelope<ActionContract.EvaluationAndSuggestion> evaluateAndSuggest(
            EvaluationContract.Input input) {
        if (outputs.isEmpty()) {
            throw new IllegalStateException("scripted evaluation output exhausted");
        }
        return outputs.removeFirst();
    }

    public synchronized int remainingOutputs() {
        return outputs.size();
    }
}

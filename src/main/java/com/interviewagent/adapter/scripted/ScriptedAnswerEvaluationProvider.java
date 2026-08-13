package com.interviewagent.adapter.scripted;

import com.interviewagent.model.contract.v2.EvaluationContract;
import com.interviewagent.model.port.AnswerEvaluationProvider;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

public final class ScriptedAnswerEvaluationProvider implements AnswerEvaluationProvider {
    private final Deque<EvaluationContract.EvaluationFacts> outputs;

    public ScriptedAnswerEvaluationProvider(List<EvaluationContract.EvaluationFacts> outputs) {
        this.outputs = new ArrayDeque<>(outputs);
    }

    @Override
    public synchronized EvaluationContract.EvaluationFacts evaluate(EvaluationContract.Input input) {
        if (outputs.isEmpty()) {
            throw new IllegalStateException("scripted answer evaluation output exhausted");
        }
        return outputs.removeFirst();
    }

    public synchronized int remainingOutputs() {
        return outputs.size();
    }
}

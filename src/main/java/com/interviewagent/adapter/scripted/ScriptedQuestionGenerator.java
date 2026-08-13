package com.interviewagent.adapter.scripted;

import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.QuestionContract;
import com.interviewagent.model.port.QuestionGenerator;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

public final class ScriptedQuestionGenerator implements QuestionGenerator {
    private final Deque<ContractEnvelope<QuestionContract.GeneratedQuestion>> outputs;

    public ScriptedQuestionGenerator(List<ContractEnvelope<QuestionContract.GeneratedQuestion>> outputs) {
        this.outputs = new ArrayDeque<>(outputs);
    }

    @Override
    public synchronized ContractEnvelope<QuestionContract.GeneratedQuestion> generate(QuestionContract.Input input) {
        if (outputs.isEmpty()) {
            throw new IllegalStateException("scripted question output exhausted");
        }
        return outputs.removeFirst();
    }

    public synchronized int remainingOutputs() {
        return outputs.size();
    }
}

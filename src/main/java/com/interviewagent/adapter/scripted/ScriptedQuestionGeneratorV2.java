package com.interviewagent.adapter.scripted;

import com.interviewagent.model.contract.v2.QuestionContract;
import com.interviewagent.model.port.QuestionGeneratorV2;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

public final class ScriptedQuestionGeneratorV2 implements QuestionGeneratorV2 {
    private final Deque<QuestionContract.GeneratedQuestion> outputs;

    public ScriptedQuestionGeneratorV2(List<QuestionContract.GeneratedQuestion> outputs) {
        this.outputs = new ArrayDeque<>(outputs);
    }

    @Override
    public synchronized QuestionContract.GeneratedQuestion generate(QuestionContract.Input input) {
        if (outputs.isEmpty()) {
            throw new IllegalStateException("scripted question output exhausted");
        }
        return outputs.removeFirst();
    }

    public synchronized int remainingOutputs() {
        return outputs.size();
    }
}

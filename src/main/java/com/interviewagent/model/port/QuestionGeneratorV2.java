package com.interviewagent.model.port;

import com.interviewagent.model.contract.v2.QuestionContract;

public interface QuestionGeneratorV2 {
    QuestionContract.GeneratedQuestion generate(QuestionContract.Input input);
}

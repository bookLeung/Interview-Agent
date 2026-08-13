package com.interviewagent.model.port;

import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.PlanContract;

public interface InterviewPlanner {
    ContractEnvelope<PlanContract.InterviewPlan> generate(PlanContract.Input input);
}

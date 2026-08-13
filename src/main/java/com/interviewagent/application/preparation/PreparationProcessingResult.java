package com.interviewagent.application.preparation;

import com.interviewagent.domain.InterviewPlanDefinition;
import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import com.interviewagent.model.gateway.ModelInvocationRecord;

import java.util.Objects;

/** Validated preparation output plus the safe metadata for its successful physical model attempt. */
public sealed interface PreparationProcessingResult
        permits PreparationProcessingResult.ResumeParsed, PreparationProcessingResult.PlanGenerated {

    ModelInvocationRecord invocation();

    record ResumeParsed(
            ContractEnvelope<ResumeContract.Profile> contract,
            ModelInvocationRecord invocation
    ) implements PreparationProcessingResult {
        public ResumeParsed {
            contract = Objects.requireNonNull(contract, "contract");
            invocation = Objects.requireNonNull(invocation, "invocation");
        }

        public ResumeContract.Profile profile() {
            return contract.result();
        }
    }

    record PlanGenerated(
            ContractEnvelope<PlanContract.InterviewPlan> contract,
            InterviewPlanDefinition domainPlan,
            ModelInvocationRecord invocation
    ) implements PreparationProcessingResult {
        public PlanGenerated {
            contract = Objects.requireNonNull(contract, "contract");
            domainPlan = Objects.requireNonNull(domainPlan, "domainPlan");
            invocation = Objects.requireNonNull(invocation, "invocation");
        }

        public PlanContract.InterviewPlan plan() {
            return contract.result();
        }
    }
}

package com.interviewagent.application.preparation;

import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;

/**
 * Supplier-neutral model boundary for the two checkpointed I4 preparation steps.
 *
 * <p>A successful call returns its invocation record for the application to save atomically with
 * the validated checkpoint. An implementation must persist a safe invocation record before it
 * propagates a physical-attempt failure, because no validated checkpoint exists in that path.
 */
public interface PreparationProcessingGateway {

    PreparationProcessingResult.ResumeParsed parseResume(
            PreparationProcessingContext context,
            ResumeContract.Input input,
            CapabilityCatalog capabilityCatalog
    );

    PreparationProcessingResult.PlanGenerated generatePlan(
            PreparationProcessingContext context,
            PlanContract.Input input,
            ResumeContract.Profile validatedProfile,
            CapabilityCatalog capabilityCatalog
    );

    default String fixtureId() {
        return null;
    }
}

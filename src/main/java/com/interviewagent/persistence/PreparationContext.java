package com.interviewagent.persistence;

import com.interviewagent.domain.LanguageHint;
import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;

import java.time.Instant;

/** Fixed, sanitized preparation context. Raw resume/JD values are never represented here. */
public record PreparationContext(
        String sessionId,
        String sanitizedResumeText,
        String sanitizedJdText,
        LanguageHint languageHint,
        String capabilityCatalogVersion,
        ResumeContract.Profile resumeProfile,
        PlanContract.InterviewPlan interviewPlan,
        ContractEnvelope<ResumeContract.Profile> resumeContract,
        ContractEnvelope<PlanContract.InterviewPlan> planContract,
        Instant createdAt,
        Instant updatedAt
) {
}

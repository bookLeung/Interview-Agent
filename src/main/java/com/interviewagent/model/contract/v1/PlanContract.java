package com.interviewagent.model.contract.v1;

import com.interviewagent.domain.Difficulty;
import com.interviewagent.domain.PriorityReasonCode;
import com.interviewagent.domain.TopicSourceType;

import java.util.List;
import java.util.Map;

public final class PlanContract {
    private PlanContract() {
    }

    public record Input(
            ContractRef resumeProfileRef,
            String sanitizedJdText,
            CapabilityCatalogView capabilityCatalog,
            PlanningPolicy planningPolicy
    ) {
    }

    public record CapabilityCatalogView(String version, String scope, List<String> capabilityIds) {
    }

    public record PlanningPolicy(
            int topicCount,
            Map<TopicSourceType, Integer> withInternshipQuota,
            Map<TopicSourceType, Integer> withoutInternshipQuota,
            List<Difficulty> allowedDifficulties,
            List<TopicSourceType> sourcePriority
    ) {
    }

    public record InterviewPlan(String planId, int planVersion, List<Topic> topics) {
    }

    public record Topic(
            String topicId,
            int order,
            TopicSourceType sourceType,
            List<ContractRef> sourceRefs,
            String title,
            String objective,
            List<String> capabilityIds,
            Difficulty initialDifficulty,
            PriorityReasonCode priorityReasonCode,
            boolean jdInfluenced,
            String replacedTopicCandidateId
    ) {
    }
}

package com.interviewagent.model.contract.v1;

import com.interviewagent.domain.ContractWarningCode;
import com.interviewagent.domain.ExperienceType;
import com.interviewagent.domain.LanguageHint;

import java.util.List;

public final class ResumeContract {
    private ResumeContract() {
    }

    public record Input(String sanitizedResumeText, LanguageHint languageHint, String capabilityCatalogVersion) {
    }

    public record Profile(
            String profileId,
            int profileVersion,
            List<Experience> experiences,
            List<Technology> technologies,
            List<ClaimedResponsibility> claimedResponsibilities,
            List<QuantifiedAchievement> quantifiedAchievements,
            List<FollowUpPoint> followUpPoints,
            List<ContractWarningCode> parseWarnings,
            List<SourceEvidence> sourceEvidence
    ) {
    }

    public record Experience(
            String experienceId,
            ExperienceType type,
            String title,
            String period,
            List<String> responsibilityIds,
            List<String> achievementIds,
            List<String> technicalChallenges,
            List<String> followUpPointIds,
            List<String> evidenceRefs
    ) {
    }

    public record Technology(String technologyId, String normalizedName, List<String> originalTerms,
                             List<String> evidenceRefs) {
    }

    public record ClaimedResponsibility(String responsibilityId, String description, String experienceId,
                                        List<String> evidenceRefs) {
    }

    public record QuantifiedAchievement(String achievementId, String description, String experienceId,
                                        List<String> evidenceRefs) {
    }

    public record FollowUpPoint(String followUpPointId, String direction, String experienceId,
                                String capabilityId, String rationale, List<String> evidenceRefs) {
    }

    public record SourceEvidence(String evidenceId, String quote, int startOffset, int endOffset) {
    }
}

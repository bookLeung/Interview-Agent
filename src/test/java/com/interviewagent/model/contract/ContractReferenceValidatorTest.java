package com.interviewagent.model.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogLoader;
import com.interviewagent.model.contract.v1.ContractReferenceValidator;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ContractReferenceValidatorTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final ContractReferenceValidator validator = new ContractReferenceValidator();
    private ResumeContract.Profile profile;
    private PlanContract.InterviewPlan plan;
    private CapabilityCatalog catalog;

    @BeforeEach
    void loadFixtures() throws Exception {
        profile = mapper.treeToValue(mapper.readTree(Path.of("fixtures/profiles/java-backend-profile.v1.json").toFile()).path("result"), ResumeContract.Profile.class);
        plan = mapper.treeToValue(mapper.readTree(Path.of("fixtures/plans/five-topic-plan.v1.json").toFile()).path("result"), PlanContract.InterviewPlan.class);
        catalog = new CapabilityCatalogLoader().loadClasspath("/capabilities/java-backend-campus-v1.yaml");
    }

    @Test
    void fixedPlanReferencesOnlyKnownExperiencesAndCapabilities() {
        assertThat(validator.validatePlan(plan, profile, catalog)).isEmpty();
    }

    @Test
    void profileEvidenceAndForeignReferencesResolve() throws Exception {
        String sanitizedResume = java.nio.file.Files.readString(Path.of("fixtures/profiles/sanitized-resume.v1.txt")).stripTrailing();

        assertThat(validator.validateResumeProfile(profile, sanitizedResume, catalog)).isEmpty();
    }

    @Test
    void rejectsOutOfBoundsProfileEvidenceReference() throws Exception {
        String sanitizedResume = java.nio.file.Files.readString(Path.of("fixtures/profiles/sanitized-resume.v1.txt")).stripTrailing();
        ArrayList<ResumeContract.Technology> technologies = new ArrayList<>(profile.technologies());
        ResumeContract.Technology original = technologies.getFirst();
        technologies.set(0, new ResumeContract.Technology(original.technologyId(), original.normalizedName(),
                original.originalTerms(), List.of("evidence-missing")));
        ResumeContract.Profile invalid = new ResumeContract.Profile(profile.profileId(), profile.profileVersion(),
                profile.experiences(), technologies, profile.claimedResponsibilities(), profile.quantifiedAchievements(),
                profile.followUpPoints(), profile.parseWarnings(), profile.sourceEvidence());

        assertThat(validator.validateResumeProfile(invalid, sanitizedResume, catalog))
                .anyMatch(message -> message.contains("unknown evidence reference"));
    }

    @Test
    void rejectsUnknownExperienceAndCapabilityReferences() {
        ArrayList<PlanContract.Topic> topics = new ArrayList<>(plan.topics());
        PlanContract.Topic original = topics.getFirst();
        topics.set(0, new PlanContract.Topic(original.topicId(), original.order(), original.sourceType(),
                java.util.List.of(new com.interviewagent.model.contract.v1.ContractRef(
                        com.interviewagent.model.contract.v1.ContractRef.RefType.EXPERIENCE, "exp-missing", null)),
                original.title(), original.objective(), java.util.List.of("frontend.react"), original.initialDifficulty(),
                original.priorityReasonCode(), original.jdInfluenced(), original.replacedTopicCandidateId()));

        assertThat(validator.validatePlan(new PlanContract.InterviewPlan(plan.planId(), plan.planVersion(), topics), profile, catalog))
                .anyMatch(message -> message.contains("unknown experience source reference"))
                .anyMatch(message -> message.contains("unknown capability reference"));
    }

    @Test
    void rejectsProfileWithoutTechnicalAnchor() throws Exception {
        String sanitizedResume = java.nio.file.Files.readString(
                Path.of("fixtures/profiles/sanitized-resume.v1.txt")).stripTrailing();
        ResumeContract.Profile invalid = new ResumeContract.Profile(profile.profileId(), profile.profileVersion(),
                List.of(), List.of(), List.of(), List.of(), List.of(), profile.parseWarnings(),
                profile.sourceEvidence());

        assertThat(validator.validateResumeProfile(invalid, sanitizedResume, catalog))
                .contains("resume must contain at least one technical anchor");
    }

    @Test
    void rejectsChildWhoseDeclaredOwnerDisagreesWithExperienceReferences() throws Exception {
        String sanitizedResume = java.nio.file.Files.readString(
                Path.of("fixtures/profiles/sanitized-resume.v1.txt")).stripTrailing();
        ArrayList<ResumeContract.ClaimedResponsibility> responsibilities =
                new ArrayList<>(profile.claimedResponsibilities());
        ResumeContract.ClaimedResponsibility original = responsibilities.getFirst();
        responsibilities.set(0, new ResumeContract.ClaimedResponsibility(original.responsibilityId(),
                original.description(), "exp-project-001", original.evidenceRefs()));
        ResumeContract.Profile invalid = new ResumeContract.Profile(profile.profileId(), profile.profileVersion(),
                profile.experiences(), profile.technologies(), responsibilities, profile.quantifiedAchievements(),
                profile.followUpPoints(), profile.parseWarnings(), profile.sourceEvidence());

        assertThat(validator.validateResumeProfile(invalid, sanitizedResume, catalog))
                .anyMatch(message -> message.contains("does not belong to experience exp-intern-001"))
                .anyMatch(message -> message.contains("is not linked from owning experience exp-project-001"));
    }

    @Test
    void rejectsTopicDifficultyOutsideCapabilityRange() {
        ArrayList<PlanContract.Topic> topics = new ArrayList<>(plan.topics());
        PlanContract.Topic original = topics.getLast();
        topics.set(4, new PlanContract.Topic(original.topicId(), original.order(), original.sourceType(),
                List.of(new com.interviewagent.model.contract.v1.ContractRef(
                        com.interviewagent.model.contract.v1.ContractRef.RefType.CAPABILITY, "java.jvm.gc", null)),
                original.title(), original.objective(), List.of("java.jvm.gc"),
                com.interviewagent.domain.Difficulty.BASIC, original.priorityReasonCode(), false, null));

        assertThat(validator.validatePlan(new PlanContract.InterviewPlan(plan.planId(), plan.planVersion(), topics),
                profile, catalog))
                .anyMatch(message -> message.contains("java.jvm.gc does not allow BASIC"));
    }
}

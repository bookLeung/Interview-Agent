package com.interviewagent.domain;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class PlanPolicyTest {
    private static final Set<Difficulty> ALL_DIFFICULTIES = EnumSet.allOf(Difficulty.class);
    private final PlanPolicy policy = new PlanPolicy();

    @Test
    void acceptsDefaultQuotaWithInternshipAndProject() {
        List<PlanPolicy.Topic> topics = List.of(
                experienceTopic("t1", 1, TopicSourceType.INTERNSHIP, "intern-1", "cap.1"),
                experienceTopic("t2", 2, TopicSourceType.INTERNSHIP, "intern-1", "cap.2"),
                experienceTopic("t3", 3, TopicSourceType.PROJECT, "project-1", "cap.3"),
                experienceTopic("t4", 4, TopicSourceType.PROJECT, "project-1", "cap.4"),
                foundationTopic("t5", 5, "cap.5", false)
        );

        assertThat(policy.validate(topics, anchors(Set.of("intern-1"), Set.of("project-1")), capabilities()))
                .isEmpty();
    }

    @Test
    void acceptsNoInternshipQuotaAndExperienceRelatedFallback() {
        List<PlanPolicy.Topic> withoutInternship = List.of(
                experienceTopic("p1", 1, TopicSourceType.PROJECT, "project-1", "cap.1"),
                experienceTopic("p2", 2, TopicSourceType.PROJECT, "project-1", "cap.2"),
                experienceTopic("p3", 3, TopicSourceType.PROJECT, "project-1", "cap.3"),
                foundationTopic("f1", 4, "cap.4", false),
                foundationTopic("f2", 5, "cap.5", false)
        );
        List<PlanPolicy.Topic> withoutProject = List.of(
                experienceTopic("i1", 1, TopicSourceType.INTERNSHIP, "intern-1", "cap.1"),
                experienceTopic("i2", 2, TopicSourceType.INTERNSHIP, "intern-1", "cap.2"),
                relatedFoundation("r1", 3, "intern-1", "cap.3"),
                relatedFoundation("r2", 4, "intern-1", "cap.4"),
                foundationTopic("f1", 5, "cap.5", false)
        );

        assertThat(policy.validate(withoutInternship, anchors(Set.of(), Set.of("project-1")), capabilities()))
                .isEmpty();
        assertThat(policy.validate(withoutProject, anchors(Set.of("intern-1"), Set.of()), capabilities()))
                .isEmpty();
    }

    @Test
    void rejectsQuotaAndSourcePriorityViolations() {
        List<PlanPolicy.Topic> topics = List.of(
                foundationTopic("f1", 1, "cap.1", false),
                experienceTopic("i1", 2, TopicSourceType.INTERNSHIP, "intern-1", "cap.2"),
                experienceTopic("i2", 3, TopicSourceType.INTERNSHIP, "intern-1", "cap.3"),
                experienceTopic("p1", 4, TopicSourceType.PROJECT, "project-1", "cap.4"),
                foundationTopic("f2", 5, "cap.5", false)
        );

        assertThat(policy.validate(topics, anchors(Set.of("intern-1"), Set.of("project-1")), capabilities()))
                .anyMatch(error -> error.contains("quota mismatch for PROJECT"))
                .anyMatch(error -> error.contains("source priority order"));
    }

    @Test
    void restrictsJdToOneIndependentFoundationReplacement() {
        List<PlanPolicy.Topic> topics = List.of(
                experienceTopic("i1", 1, TopicSourceType.INTERNSHIP, "intern-1", "cap.1"),
                experienceTopic("i2", 2, TopicSourceType.INTERNSHIP, "intern-1", "cap.2"),
                experienceTopic("p1", 3, TopicSourceType.PROJECT, "project-1", "cap.3"),
                jdInfluencedExperienceTopic("p2", 4, "project-1", "cap.4"),
                foundationTopic("f1", 5, "cap.5", true)
        );

        assertThat(policy.validate(topics, anchors(Set.of("intern-1"), Set.of("project-1")), capabilities()))
                .anyMatch(error -> error.contains("at most one topic"))
                .anyMatch(error -> error.contains("only replace an independent foundation"));
    }

    @Test
    void rejectsDuplicateTopicScopeAndUnsupportedCapabilityDifficulty() {
        PlanPolicy.Topic first = foundationTopic("f1", 4, "cap.limited", false);
        PlanPolicy.Topic duplicate = new PlanPolicy.Topic("f2", 5, TopicSourceType.INDEPENDENT_FOUNDATION,
                first.sourceRefs(), "  " + first.title().toUpperCase() + "  ", first.capabilityIds(),
                Difficulty.BASIC, PriorityReasonCode.INDEPENDENT_FOUNDATION_FILL, false, null);
        List<PlanPolicy.Topic> topics = List.of(
                experienceTopic("p1", 1, TopicSourceType.PROJECT, "project-1", "cap.1"),
                experienceTopic("p2", 2, TopicSourceType.PROJECT, "project-1", "cap.2"),
                experienceTopic("p3", 3, TopicSourceType.PROJECT, "project-1", "cap.3"),
                first,
                duplicate
        );
        Map<String, Set<Difficulty>> capabilities = new java.util.HashMap<>(capabilities());
        capabilities.put("cap.limited", Set.of(Difficulty.INTERMEDIATE, Difficulty.ADVANCED));

        assertThat(policy.validate(topics, anchors(Set.of(), Set.of("project-1")), capabilities))
                .anyMatch(error -> error.contains("duplicate topic title"))
                .anyMatch(error -> error.contains("duplicate topic source and capability scope"))
                .anyMatch(error -> error.contains("does not allow BASIC"));
    }

    private PlanPolicy.ResumeAnchors anchors(Set<String> internships, Set<String> projects) {
        return new PlanPolicy.ResumeAnchors(internships, projects, true, true);
    }

    private Map<String, Set<Difficulty>> capabilities() {
        return Map.of("cap.1", ALL_DIFFICULTIES, "cap.2", ALL_DIFFICULTIES,
                "cap.3", ALL_DIFFICULTIES, "cap.4", ALL_DIFFICULTIES,
                "cap.5", ALL_DIFFICULTIES, "cap.limited", ALL_DIFFICULTIES);
    }

    private PlanPolicy.Topic experienceTopic(String id, int order, TopicSourceType type,
                                             String experienceId, String capabilityId) {
        PriorityReasonCode reason = type == TopicSourceType.INTERNSHIP
                ? PriorityReasonCode.INTERNSHIP_PRIORITY : PriorityReasonCode.PROJECT_PRIORITY;
        return new PlanPolicy.Topic(id, order, type,
                List.of(new PlanPolicy.SourceRef(PlanPolicy.SourceRefType.EXPERIENCE, experienceId)),
                "Title " + id, List.of(capabilityId), Difficulty.INTERMEDIATE, reason, false, null);
    }

    private PlanPolicy.Topic jdInfluencedExperienceTopic(String id, int order, String experienceId,
                                                         String capabilityId) {
        return new PlanPolicy.Topic(id, order, TopicSourceType.PROJECT,
                List.of(new PlanPolicy.SourceRef(PlanPolicy.SourceRefType.EXPERIENCE, experienceId)),
                "Title " + id, List.of(capabilityId), Difficulty.INTERMEDIATE,
                PriorityReasonCode.JD_REPLACED_LOW_PRIORITY, true, "candidate-" + id);
    }

    private PlanPolicy.Topic relatedFoundation(String id, int order, String experienceId, String capabilityId) {
        return new PlanPolicy.Topic(id, order, TopicSourceType.EXPERIENCE_RELATED_FOUNDATION,
                List.of(new PlanPolicy.SourceRef(PlanPolicy.SourceRefType.EXPERIENCE, experienceId),
                        new PlanPolicy.SourceRef(PlanPolicy.SourceRefType.CAPABILITY, capabilityId)),
                "Title " + id, List.of(capabilityId), Difficulty.BASIC,
                PriorityReasonCode.EXPERIENCE_RELATED_FOUNDATION_FILL, false, null);
    }

    private PlanPolicy.Topic foundationTopic(String id, int order, String capabilityId, boolean jdInfluenced) {
        return new PlanPolicy.Topic(id, order, TopicSourceType.INDEPENDENT_FOUNDATION,
                List.of(new PlanPolicy.SourceRef(PlanPolicy.SourceRefType.CAPABILITY, capabilityId)),
                "Title " + id, List.of(capabilityId), Difficulty.BASIC,
                jdInfluenced ? PriorityReasonCode.JD_REPLACED_LOW_PRIORITY
                        : PriorityReasonCode.INDEPENDENT_FOUNDATION_FILL,
                jdInfluenced, jdInfluenced ? "candidate-" + id : null);
    }
}

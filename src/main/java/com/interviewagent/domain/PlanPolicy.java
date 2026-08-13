package com.interviewagent.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Deterministic validation for a model-proposed five-topic plan.
 *
 * <p>The policy deliberately consumes small immutable views rather than model-contract types so the
 * domain remains independent from JSON envelopes and provider adapters.</p>
 */
public final class PlanPolicy {
    public static final int REQUIRED_TOPIC_COUNT = 5;

    public enum SourceRefType {
        EXPERIENCE,
        CAPABILITY
    }

    public record SourceRef(SourceRefType type, String id) {
    }

    public record Topic(
            String topicId,
            int order,
            TopicSourceType sourceType,
            List<SourceRef> sourceRefs,
            String title,
            List<String> capabilityIds,
            Difficulty initialDifficulty,
            PriorityReasonCode priorityReasonCode,
            boolean jdInfluenced,
            String replacedTopicCandidateId
    ) {
        public Topic {
            sourceRefs = List.copyOf(sourceRefs);
            capabilityIds = List.copyOf(capabilityIds);
        }
    }

    public record ResumeAnchors(
            Set<String> internshipExperienceIds,
            Set<String> projectExperienceIds,
            boolean hasTechnologyAnchor,
            boolean hasFollowUpAnchor
    ) {
        public ResumeAnchors {
            internshipExperienceIds = Set.copyOf(internshipExperienceIds);
            projectExperienceIds = Set.copyOf(projectExperienceIds);
        }

        public boolean hasInternship() {
            return !internshipExperienceIds.isEmpty();
        }

        public boolean hasProject() {
            return !projectExperienceIds.isEmpty();
        }

        public boolean hasTechnicalAnchor() {
            return hasInternship() || hasProject() || hasTechnologyAnchor || hasFollowUpAnchor;
        }
    }

    public List<String> validate(List<Topic> topics, ResumeAnchors anchors,
                                 Map<String, Set<Difficulty>> capabilityDifficulties) {
        List<String> errors = new ArrayList<>();
        if (topics == null || topics.size() != REQUIRED_TOPIC_COUNT) {
            return List.of("plan must contain exactly 5 topics");
        }
        if (anchors == null || !anchors.hasTechnicalAnchor()) {
            errors.add("resume must contain at least one technical anchor");
        }

        validateSourceDistribution(topics, anchors, errors);
        validatePriorityOrder(topics, errors);
        validateJdInfluence(topics, errors);
        validateDuplicates(topics, errors);
        for (Topic topic : topics) {
            validateTopic(topic, anchors, capabilityDifficulties, errors);
        }
        return List.copyOf(errors);
    }

    private void validateSourceDistribution(List<Topic> topics, ResumeAnchors anchors, List<String> errors) {
        Map<TopicSourceType, Long> actual = topics.stream().collect(Collectors.groupingBy(
                Topic::sourceType, () -> new HashMap<>(), Collectors.counting()));
        Map<TopicSourceType, Integer> expected = expectedDistribution(anchors);
        for (TopicSourceType type : TopicSourceType.values()) {
            long actualCount = actual.getOrDefault(type, 0L);
            int expectedCount = expected.getOrDefault(type, 0);
            if (actualCount != expectedCount) {
                errors.add("topic quota mismatch for " + type + ": expected " + expectedCount
                        + " but was " + actualCount);
            }
        }
    }

    private Map<TopicSourceType, Integer> expectedDistribution(ResumeAnchors anchors) {
        Map<TopicSourceType, Integer> expected = new HashMap<>();
        if (anchors.hasInternship()) {
            expected.put(TopicSourceType.INTERNSHIP, 2);
            if (anchors.hasProject()) {
                expected.put(TopicSourceType.PROJECT, 2);
            } else {
                expected.put(TopicSourceType.EXPERIENCE_RELATED_FOUNDATION, 2);
            }
            expected.put(TopicSourceType.INDEPENDENT_FOUNDATION, 1);
        } else if (anchors.hasProject()) {
            expected.put(TopicSourceType.PROJECT, 3);
            expected.put(TopicSourceType.INDEPENDENT_FOUNDATION, 2);
        } else {
            // With only technology/follow-up anchors there is no experience to which a foundation
            // topic can truthfully be attached, so all five slots fall back to independent topics.
            expected.put(TopicSourceType.INDEPENDENT_FOUNDATION, 5);
        }
        return expected;
    }

    private void validatePriorityOrder(List<Topic> topics, List<String> errors) {
        List<Topic> ordered = topics.stream().sorted(Comparator.comparingInt(Topic::order)).toList();
        int previous = -1;
        for (Topic topic : ordered) {
            int priority = sourcePriority(topic.sourceType());
            if (priority < previous) {
                errors.add("topic source priority order is invalid at: " + topic.topicId());
            }
            previous = Math.max(previous, priority);
        }
    }

    private int sourcePriority(TopicSourceType type) {
        return switch (type) {
            case INTERNSHIP -> 0;
            case PROJECT -> 1;
            case EXPERIENCE_RELATED_FOUNDATION -> 2;
            case INDEPENDENT_FOUNDATION -> 3;
        };
    }

    private void validateJdInfluence(List<Topic> topics, List<String> errors) {
        List<Topic> influenced = topics.stream().filter(Topic::jdInfluenced).toList();
        if (influenced.size() > 1) {
            errors.add("JD may influence at most one topic");
        }
        for (Topic topic : topics) {
            if (topic.jdInfluenced()) {
                if (topic.sourceType() != TopicSourceType.INDEPENDENT_FOUNDATION) {
                    errors.add("JD may only replace an independent foundation topic: " + topic.topicId());
                }
                if (topic.priorityReasonCode() != PriorityReasonCode.JD_REPLACED_LOW_PRIORITY) {
                    errors.add("JD-influenced topic must use JD_REPLACED_LOW_PRIORITY: " + topic.topicId());
                }
                if (topic.replacedTopicCandidateId() == null || topic.replacedTopicCandidateId().isBlank()) {
                    errors.add("JD-influenced topic must identify the replaced candidate: " + topic.topicId());
                }
            } else if (topic.replacedTopicCandidateId() != null) {
                errors.add("non-JD topic must not identify a replaced candidate: " + topic.topicId());
            }
        }
    }

    private void validateDuplicates(List<Topic> topics, List<String> errors) {
        Set<String> titles = new HashSet<>();
        Set<String> signatures = new HashSet<>();
        for (Topic topic : topics) {
            String normalizedTitle = topic.title() == null ? "" : topic.title().trim()
                    .replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
            if (!titles.add(normalizedTitle)) {
                errors.add("duplicate topic title: " + topic.topicId());
            }
            String refs = topic.sourceRefs().stream()
                    .map(ref -> ref.type() + ":" + ref.id())
                    .sorted().collect(Collectors.joining(","));
            String capabilities = topic.capabilityIds().stream().sorted().collect(Collectors.joining(","));
            String signature = topic.sourceType() + "|" + refs + "|" + capabilities;
            if (!signatures.add(signature)) {
                errors.add("duplicate topic source and capability scope: " + topic.topicId());
            }
        }
    }

    private void validateTopic(Topic topic, ResumeAnchors anchors,
                               Map<String, Set<Difficulty>> capabilityDifficulties, List<String> errors) {
        Set<String> experienceRefs = topic.sourceRefs().stream()
                .filter(ref -> ref.type() == SourceRefType.EXPERIENCE)
                .map(SourceRef::id).collect(Collectors.toSet());
        Set<String> capabilityRefs = topic.sourceRefs().stream()
                .filter(ref -> ref.type() == SourceRefType.CAPABILITY)
                .map(SourceRef::id).collect(Collectors.toSet());

        switch (topic.sourceType()) {
            case INTERNSHIP -> {
                if (experienceRefs.stream().noneMatch(anchors.internshipExperienceIds()::contains)) {
                    errors.add("internship topic must reference an internship: " + topic.topicId());
                }
                requireReason(topic, PriorityReasonCode.INTERNSHIP_PRIORITY, errors);
            }
            case PROJECT -> {
                if (experienceRefs.stream().noneMatch(anchors.projectExperienceIds()::contains)) {
                    errors.add("project topic must reference a project: " + topic.topicId());
                }
                requireReason(topic, PriorityReasonCode.PROJECT_PRIORITY, errors);
            }
            case EXPERIENCE_RELATED_FOUNDATION -> {
                Set<String> allExperiences = new HashSet<>(anchors.internshipExperienceIds());
                allExperiences.addAll(anchors.projectExperienceIds());
                if (experienceRefs.stream().noneMatch(allExperiences::contains) || capabilityRefs.isEmpty()) {
                    errors.add("experience-related foundation must reference experience and capability: "
                            + topic.topicId());
                }
                requireReason(topic, PriorityReasonCode.EXPERIENCE_RELATED_FOUNDATION_FILL, errors);
            }
            case INDEPENDENT_FOUNDATION -> {
                if (!experienceRefs.isEmpty() || capabilityRefs.isEmpty()) {
                    errors.add("independent foundation must reference capability only: " + topic.topicId());
                }
                if (!topic.jdInfluenced()
                        && topic.priorityReasonCode() != PriorityReasonCode.INDEPENDENT_FOUNDATION_FILL
                        && topic.priorityReasonCode() != PriorityReasonCode.CAPABILITY_CATALOG_FALLBACK) {
                    errors.add("invalid priority reason for independent foundation: " + topic.topicId());
                }
            }
        }

        for (String capabilityId : topic.capabilityIds()) {
            Set<Difficulty> allowed = capabilityDifficulties.get(capabilityId);
            if (allowed == null) {
                errors.add("unknown capability reference: " + capabilityId);
            } else if (!allowed.contains(topic.initialDifficulty())) {
                errors.add("capability " + capabilityId + " does not allow " + topic.initialDifficulty()
                        + " for topic " + topic.topicId());
            }
        }
    }

    private void requireReason(Topic topic, PriorityReasonCode expected, List<String> errors) {
        if (topic.priorityReasonCode() != expected) {
            errors.add("invalid priority reason for " + topic.sourceType() + ": " + topic.topicId());
        }
    }
}

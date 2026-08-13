package com.interviewagent.model.contract.v1;

import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogValidator;
import com.interviewagent.domain.Difficulty;
import com.interviewagent.domain.TopicSourceType;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ContractReferenceValidator {
    private final CapabilityCatalogValidator capabilityValidator = new CapabilityCatalogValidator();

    public List<String> validateResumeProfile(ResumeContract.Profile profile, String sanitizedResume,
                                              CapabilityCatalog catalog) {
        List<String> errors = new ArrayList<>();
        Set<String> experienceIds = uniqueIds(profile.experiences(), ResumeContract.Experience::experienceId,
                "experience", errors);
        Set<String> evidenceIds = uniqueIds(profile.sourceEvidence(), ResumeContract.SourceEvidence::evidenceId,
                "source evidence", errors);
        Set<String> followUpIds = uniqueIds(profile.followUpPoints(), ResumeContract.FollowUpPoint::followUpPointId,
                "follow-up point", errors);
        Set<String> responsibilityIds = uniqueIds(profile.claimedResponsibilities(),
                ResumeContract.ClaimedResponsibility::responsibilityId, "responsibility", errors);
        Set<String> achievementIds = uniqueIds(profile.quantifiedAchievements(),
                ResumeContract.QuantifiedAchievement::achievementId, "achievement", errors);
        uniqueIds(profile.technologies(), ResumeContract.Technology::technologyId, "technology", errors);

        if (profile.experiences().isEmpty() && profile.technologies().isEmpty()
                && profile.followUpPoints().isEmpty()) {
            errors.add("resume must contain at least one technical anchor");
        }

        Map<String, ResumeContract.ClaimedResponsibility> responsibilitiesById = profile.claimedResponsibilities()
                .stream().collect(Collectors.toMap(ResumeContract.ClaimedResponsibility::responsibilityId,
                        Function.identity(), (first, ignored) -> first));
        Map<String, ResumeContract.QuantifiedAchievement> achievementsById = profile.quantifiedAchievements()
                .stream().collect(Collectors.toMap(ResumeContract.QuantifiedAchievement::achievementId,
                        Function.identity(), (first, ignored) -> first));
        Map<String, ResumeContract.FollowUpPoint> followUpsById = profile.followUpPoints().stream()
                .collect(Collectors.toMap(ResumeContract.FollowUpPoint::followUpPointId,
                        Function.identity(), (first, ignored) -> first));

        for (ResumeContract.SourceEvidence evidence : profile.sourceEvidence()) {
            if (evidence.startOffset() < 0 || evidence.endOffset() <= evidence.startOffset()
                    || evidence.endOffset() > sanitizedResume.length()) {
                errors.add("evidence offsets out of bounds: " + evidence.evidenceId());
            } else if (!sanitizedResume.substring(evidence.startOffset(), evidence.endOffset()).equals(evidence.quote())) {
                errors.add("evidence quote does not match sanitized resume: " + evidence.evidenceId());
            }
        }
        for (ResumeContract.Experience experience : profile.experiences()) {
            requireAllKnown(experience.evidenceRefs(), evidenceIds, "evidence", experience.experienceId(), errors);
            requireAllKnown(experience.followUpPointIds(), followUpIds, "follow-up point", experience.experienceId(), errors);
            requireAllKnown(experience.responsibilityIds(), responsibilityIds, "responsibility", experience.experienceId(), errors);
            requireAllKnown(experience.achievementIds(), achievementIds, "achievement", experience.experienceId(), errors);
            for (String id : experience.responsibilityIds()) {
                ResumeContract.ClaimedResponsibility responsibility = responsibilitiesById.get(id);
                if (responsibility != null && !experience.experienceId().equals(responsibility.experienceId())) {
                    errors.add("responsibility " + id + " does not belong to experience "
                            + experience.experienceId());
                }
            }
            for (String id : experience.achievementIds()) {
                ResumeContract.QuantifiedAchievement achievement = achievementsById.get(id);
                if (achievement != null && !experience.experienceId().equals(achievement.experienceId())) {
                    errors.add("achievement " + id + " does not belong to experience "
                            + experience.experienceId());
                }
            }
            for (String id : experience.followUpPointIds()) {
                ResumeContract.FollowUpPoint point = followUpsById.get(id);
                if (point != null && !experience.experienceId().equals(point.experienceId())) {
                    errors.add("follow-up point " + id + " does not belong to experience "
                            + experience.experienceId());
                }
            }
        }
        for (ResumeContract.Technology technology : profile.technologies()) {
            requireAllKnown(technology.evidenceRefs(), evidenceIds, "evidence", technology.technologyId(), errors);
        }
        for (ResumeContract.ClaimedResponsibility item : profile.claimedResponsibilities()) {
            requireKnown(item.experienceId(), experienceIds, "experience", item.responsibilityId(), errors);
            requireAllKnown(item.evidenceRefs(), evidenceIds, "evidence", item.responsibilityId(), errors);
            requireOwnedByExperience(item.responsibilityId(), item.experienceId(), profile.experiences(),
                    ResumeContract.Experience::responsibilityIds, "responsibility", errors);
        }
        for (ResumeContract.QuantifiedAchievement item : profile.quantifiedAchievements()) {
            requireKnown(item.experienceId(), experienceIds, "experience", item.achievementId(), errors);
            requireAllKnown(item.evidenceRefs(), evidenceIds, "evidence", item.achievementId(), errors);
            requireOwnedByExperience(item.achievementId(), item.experienceId(), profile.experiences(),
                    ResumeContract.Experience::achievementIds, "achievement", errors);
        }
        for (ResumeContract.FollowUpPoint point : profile.followUpPoints()) {
            if (point.experienceId() != null) {
                requireKnown(point.experienceId(), experienceIds, "experience", point.followUpPointId(), errors);
            }
            errors.addAll(capabilityValidator.validateReferences(catalog, List.of(point.capabilityId())));
            requireAllKnown(point.evidenceRefs(), evidenceIds, "evidence", point.followUpPointId(), errors);
            if (point.experienceId() != null) {
                requireOwnedByExperience(point.followUpPointId(), point.experienceId(), profile.experiences(),
                        ResumeContract.Experience::followUpPointIds, "follow-up point", errors);
            }
        }
        return List.copyOf(errors);
    }

    public List<String> validatePlan(PlanContract.InterviewPlan plan, ResumeContract.Profile profile,
                                     CapabilityCatalog catalog) {
        List<String> errors = new ArrayList<>();
        if (plan.topics().size() != 5) {
            errors.add("plan must contain exactly 5 topics");
        }
        Set<String> topicIds = uniqueIds(plan.topics(), PlanContract.Topic::topicId, "topic", errors);
        Set<Integer> orders = plan.topics().stream().map(PlanContract.Topic::order).collect(Collectors.toSet());
        if (!orders.equals(Set.of(1, 2, 3, 4, 5))) {
            errors.add("topic order must be the continuous range 1..5");
        }
        Map<String, ResumeContract.Experience> experiencesById = profile.experiences().stream()
                .collect(Collectors.toMap(ResumeContract.Experience::experienceId, Function.identity()));
        Map<String, Set<Difficulty>> capabilityDifficulties = catalog.nodes().stream().collect(Collectors.toMap(
                CapabilityCatalog.CapabilityNode::id,
                node -> Set.copyOf(node.allowedDifficulties()),
                (first, ignored) -> first));
        for (PlanContract.Topic topic : plan.topics()) {
            errors.addAll(capabilityValidator.validateReferences(catalog, topic.capabilityIds()));
            for (String capabilityId : topic.capabilityIds()) {
                Set<Difficulty> allowed = capabilityDifficulties.get(capabilityId);
                if (allowed != null && !allowed.contains(topic.initialDifficulty())) {
                    errors.add("capability " + capabilityId + " does not allow " + topic.initialDifficulty()
                            + " for topic " + topic.topicId());
                }
            }
            if ((topic.sourceType() == TopicSourceType.INTERNSHIP || topic.sourceType() == TopicSourceType.PROJECT)
                    && topic.initialDifficulty() != Difficulty.INTERMEDIATE) {
                errors.add("experience topic must start at INTERMEDIATE: " + topic.topicId());
            }
            for (ContractRef ref : topic.sourceRefs()) {
                if (ref.type() == ContractRef.RefType.EXPERIENCE && !experiencesById.containsKey(ref.id())) {
                    errors.add("unknown experience source reference: " + ref.id());
                } else if (ref.type() == ContractRef.RefType.EXPERIENCE
                        && topic.sourceType() == TopicSourceType.INTERNSHIP
                        && experiencesById.get(ref.id()).type() != com.interviewagent.domain.ExperienceType.INTERNSHIP) {
                    errors.add("internship topic must reference an internship: " + ref.id());
                } else if (ref.type() == ContractRef.RefType.EXPERIENCE
                        && topic.sourceType() == TopicSourceType.PROJECT
                        && experiencesById.get(ref.id()).type() != com.interviewagent.domain.ExperienceType.PROJECT) {
                    errors.add("project topic must reference a project: " + ref.id());
                }
                if (ref.type() == ContractRef.RefType.CAPABILITY) {
                    errors.addAll(capabilityValidator.validateReferences(catalog, List.of(ref.id())));
                    if (!topic.capabilityIds().contains(ref.id())) {
                        errors.add("capability source reference is not in topic capabilityIds: " + ref.id());
                    }
                } else if (ref.type() != ContractRef.RefType.EXPERIENCE) {
                    errors.add("unsupported topic source reference type: " + ref.type());
                }
            }
            if (topic.jdInfluenced() && (topic.replacedTopicCandidateId() == null
                    || topic.replacedTopicCandidateId().isBlank())) {
                errors.add("JD-influenced topic must identify the replaced candidate: " + topic.topicId());
            }
        }
        if (topicIds.size() != plan.topics().size()) {
            errors.add("topic ids must be unique");
        }
        return List.copyOf(errors);
    }

    private <T> Set<String> uniqueIds(List<T> values, Function<T, String> idExtractor, String label,
                                      List<String> errors) {
        Set<String> ids = new HashSet<>();
        for (T value : values) {
            String id = idExtractor.apply(value);
            if (!ids.add(id)) {
                errors.add("duplicate " + label + " id: " + id);
            }
        }
        return ids;
    }

    private void requireAllKnown(List<String> refs, Set<String> known, String refType, String owner,
                                 List<String> errors) {
        for (String ref : refs) {
            requireKnown(ref, known, refType, owner, errors);
        }
    }

    private void requireKnown(String ref, Set<String> known, String refType, String owner, List<String> errors) {
        if (!known.contains(ref)) {
            errors.add("unknown " + refType + " reference " + ref + " from " + owner);
        }
    }

    private void requireOwnedByExperience(String childId, String experienceId,
                                          List<ResumeContract.Experience> experiences,
                                          Function<ResumeContract.Experience, List<String>> ids,
                                          String label, List<String> errors) {
        if (experienceId == null) {
            return;
        }
        boolean linked = experiences.stream()
                .filter(experience -> experience.experienceId().equals(experienceId))
                .map(ids)
                .anyMatch(values -> values.contains(childId));
        if (!linked) {
            errors.add(label + " " + childId + " is not linked from owning experience " + experienceId);
        }
    }
}

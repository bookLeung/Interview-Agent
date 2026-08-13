package com.interviewagent.application;

import com.interviewagent.domain.*;
import com.interviewagent.persistence.JdbcInterviewStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Deterministic initial question source. Candidate text uses only the safe topic title. */
public final class InitialQuestionBundleService {
    private final IdentifierGenerator identifiers;
    private final QuestionBundleIssuer issuer;
    private final JdbcInterviewStore store;
    private final QuestionPolicy questionPolicy;

    public InitialQuestionBundleService(IdentifierGenerator identifiers, QuestionBundleIssuer issuer,
                                        JdbcInterviewStore store, QuestionPolicy questionPolicy) {
        this.identifiers = identifiers;
        this.issuer = issuer;
        this.store = store;
        this.questionPolicy = questionPolicy;
    }

    public QuestionBundle issue(InterviewSession ready, String issuerWorkId) {
        PlannedTopic topic = ready.plan().topics().getFirst();
        if (topic.capabilityIds().size() > SafeFocusDimension.values().length) {
            throw new DomainRuleViolation("initial required criteria exceed safe focus dimension capacity");
        }
        List<String> capabilityRefs = topic.capabilityIds().stream().map(id -> "CAPABILITY:" + id).toList();
        InterviewQuestion question = new InterviewQuestion(identifiers.nextId("question"),
                questionText(topic), QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START,
                topic.topicId(), topic.initialDifficulty(), capabilityRefs, capabilityRefs);

        List<QuestionAssessmentPlanDraft.CriterionDraft> required = new ArrayList<>();
        for (int index = 0; index < topic.capabilityIds().size(); index++) {
            String capability = topic.capabilityIds().get(index);
            required.add(new QuestionAssessmentPlanDraft.CriterionDraft(
                    requiredCriterion(index, topic.initialDifficulty()), capability,
                    requiredDimension(topic.initialDifficulty(), index)));
        }
        List<QuestionAssessmentPlanDraft.CriterionDraft> optional = new ArrayList<>();
        if (topic.initialDifficulty() == Difficulty.ADVANCED) {
            for (int index = 0; index < topic.capabilityIds().size(); index++) {
                optional.add(new QuestionAssessmentPlanDraft.CriterionDraft(
                        "分析当前问题第 " + (index + 1) + " 个内部能力范围在复杂约束下的取舍",
                        topic.capabilityIds().get(index), SafeFocusDimension.TRADE_OFF));
            }
        }
        QuestionBundle bundle = issuer.issue(ready.sessionId(), issuerWorkId,
                new QuestionBundleDraft(question, new QuestionAssessmentPlanDraft(required, optional)),
                topic.capabilityIds(), QuestionBundleSource.SYSTEM_PREPARATION_TEMPLATE,
                QuestionOriginType.INITIAL_TOPIC_PLAN, topic.topicId(), ready.plan().planVersion(),
                Set.copyOf(store.listQuestionFingerprints(ready.sessionId())));
        questionPolicy.validateStartQuestion(ready, bundle.question());
        return bundle;
    }

    private String questionText(PlannedTopic topic) {
        String title = bounded(topic.title(), 120, "当前主题");
        return switch (topic.initialDifficulty()) {
            case BASIC -> "请用一个具体例子解释“" + title + "”的核心概念。";
            case INTERMEDIATE -> "请结合一次实际设计，说明“" + title + "”的机制和关键取舍。";
            case ADVANCED -> "请分析“" + title + "”在复杂约束下的机制、取舍与失败边界。";
        };
    }

    private String requiredCriterion(int index, Difficulty difficulty) {
        return switch (difficulty) {
            case BASIC -> "解释当前问题第 " + (index + 1) + " 个内部能力范围的核心定义并给出可验证例子";
            case INTERMEDIATE -> "说明当前问题第 " + (index + 1) + " 个内部能力范围的核心机制与实践依据";
            case ADVANCED -> "分析当前问题第 " + (index + 1) + " 个内部能力范围的失败模式与支撑依据";
        };
    }

    private SafeFocusDimension requiredDimension(Difficulty difficulty, int index) {
        SafeFocusDimension[] order = switch (difficulty) {
            case BASIC -> new SafeFocusDimension[]{SafeFocusDimension.DEFINITION, SafeFocusDimension.EVIDENCE,
                    SafeFocusDimension.BOUNDARY, SafeFocusDimension.TRIGGER_CONDITION,
                    SafeFocusDimension.MECHANISM, SafeFocusDimension.OBSERVABILITY,
                    SafeFocusDimension.FAILURE_MODE, SafeFocusDimension.RECOVERY,
                    SafeFocusDimension.CONCURRENCY_CONFLICT, SafeFocusDimension.TRADE_OFF};
            case INTERMEDIATE -> new SafeFocusDimension[]{SafeFocusDimension.MECHANISM,
                    SafeFocusDimension.TRADE_OFF, SafeFocusDimension.OBSERVABILITY,
                    SafeFocusDimension.TRIGGER_CONDITION, SafeFocusDimension.FAILURE_MODE,
                    SafeFocusDimension.RECOVERY, SafeFocusDimension.CONCURRENCY_CONFLICT,
                    SafeFocusDimension.EVIDENCE, SafeFocusDimension.BOUNDARY,
                    SafeFocusDimension.DEFINITION};
            case ADVANCED -> new SafeFocusDimension[]{SafeFocusDimension.FAILURE_MODE,
                    SafeFocusDimension.RECOVERY, SafeFocusDimension.CONCURRENCY_CONFLICT,
                    SafeFocusDimension.TRADE_OFF, SafeFocusDimension.OBSERVABILITY,
                    SafeFocusDimension.BOUNDARY, SafeFocusDimension.EVIDENCE,
                    SafeFocusDimension.TRIGGER_CONDITION, SafeFocusDimension.MECHANISM,
                    SafeFocusDimension.DEFINITION};
        };
        return order[index];
    }

    private String bounded(String value, int maxLength, String fallback) {
        String safe = value == null || value.isBlank() ? fallback : value.strip();
        return safe.substring(0, Math.min(safe.length(), maxLength));
    }
}

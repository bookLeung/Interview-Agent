package com.interviewagent.domain;

public record QuestionBundleDraft(
        InterviewQuestion question,
        QuestionAssessmentPlanDraft assessmentPlan
) {
    public QuestionBundleDraft {
        if (question == null || assessmentPlan == null) {
            throw new DomainRuleViolation("question and assessment plan draft must be generated together");
        }
    }
}

package com.interviewagent.application;

import com.interviewagent.domain.QuestionBundleDraft;
import com.interviewagent.model.contract.v2.QuestionContract;
import com.interviewagent.model.gateway.ModelInvocationRecord;

public record GeneratedQuestionResult(
        QuestionBundleDraft bundleDraft,
        QuestionContract.GeneratedQuestion contract,
        ModelInvocationRecord invocation
) {
    public GeneratedQuestionResult(QuestionBundleDraft bundleDraft) {
        this(bundleDraft, null, null);
    }

    public GeneratedQuestionResult {
        if (bundleDraft == null || bundleDraft.question() == null || bundleDraft.assessmentPlan() == null) {
            throw new IllegalArgumentException("generated question result requires a complete bundle draft");
        }
    }

    public com.interviewagent.domain.InterviewQuestion question() {
        return bundleDraft.question();
    }
}

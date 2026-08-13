package com.interviewagent.domain;

public record EvaluationClarificationNeed(
        String clarificationNeedId,
        String evidenceRef,
        String unresolvedMeaning,
        ClarificationJudgmentImpact judgmentImpact
) {
}

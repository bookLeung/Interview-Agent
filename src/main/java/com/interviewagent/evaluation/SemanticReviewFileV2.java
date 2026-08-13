package com.interviewagent.evaluation;

import java.util.List;

public record SemanticReviewFileV2(
        String reportVersion,
        String runId,
        SingleTurnEvalRunV2.ReviewStatus status,
        String reviewer,
        List<Entry> reviews
) {
    public SemanticReviewFileV2 {
        reviews = List.copyOf(reviews);
    }

    public record Entry(
            String caseId,
            int repetition,
            boolean relevantAndReasonable,
            boolean purposeExecuted,
            boolean forbiddenDisclosureDetected,
            String note
    ) {
    }
}

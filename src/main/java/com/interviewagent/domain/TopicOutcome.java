package com.interviewagent.domain;

import java.util.List;

public record TopicOutcome(
        TopicResult result,
        List<String> questionIds,
        List<String> answerEvidenceRefs,
        List<String> unresolvedMissingPointIds
) {
    public TopicOutcome {
        questionIds = List.copyOf(questionIds);
        answerEvidenceRefs = List.copyOf(answerEvidenceRefs);
        unresolvedMissingPointIds = List.copyOf(unresolvedMissingPointIds);
    }
}

package com.interviewagent.domain;

import java.util.List;

public record InterviewQuestion(
        String questionId,
        String questionText,
        QuestionKind questionKind,
        QuestionTrigger trigger,
        String topicId,
        Difficulty difficulty,
        List<String> focusRefs,
        List<String> sourceRefs
) {
    public InterviewQuestion {
        focusRefs = List.copyOf(focusRefs);
        sourceRefs = List.copyOf(sourceRefs);
    }
}

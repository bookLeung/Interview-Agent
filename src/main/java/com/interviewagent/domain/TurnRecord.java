package com.interviewagent.domain;

public record TurnRecord(
        String topicId,
        InterviewQuestion question,
        InterviewAnswer answer,
        AnswerEvaluation evaluation,
        ActionSuggestion suggestion,
        FinalActionDecision decision
) {
}

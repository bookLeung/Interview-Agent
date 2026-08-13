package com.interviewagent.domain;

public record InterviewAnswer(
        String answerId,
        String questionId,
        AnswerSubmissionType submissionType,
        String answerText
) {
    public static InterviewAnswer text(String answerId, String questionId, String answerText) {
        return new InterviewAnswer(answerId, questionId, AnswerSubmissionType.TEXT, answerText);
    }

    public static InterviewAnswer skipped(String answerId, String questionId) {
        return new InterviewAnswer(answerId, questionId, AnswerSubmissionType.SKIPPED, null);
    }
}

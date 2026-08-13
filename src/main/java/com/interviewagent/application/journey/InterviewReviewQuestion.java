package com.interviewagent.application.journey;

import com.interviewagent.domain.AnswerSubmissionType;
import com.interviewagent.domain.QuestionKind;

/** 候选人可见的问答记录；内部评价事实和标准答案均不输出。 */
public record InterviewReviewQuestion(
        String questionId,
        String questionText,
        QuestionKind questionKind,
        boolean resolved,
        AnswerSubmissionType answerSubmissionType,
        String answerText
) {
}

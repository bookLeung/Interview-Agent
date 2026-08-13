package com.interviewagent.application;

import com.interviewagent.domain.FinalActionDecision;
import com.interviewagent.domain.InterviewAnswer;
import com.interviewagent.domain.InterviewSession;
import com.interviewagent.domain.QuestionAssessmentPlan;
import com.interviewagent.domain.SafeFollowUpCue;

/** Strong turn-processing port: assessment plan and safe cue are mandatory trust-boundary inputs. */
public interface TurnProcessingGateway {
    EvaluationResult evaluate(TurnProcessingContext context,
                              InterviewSession session,
                              InterviewAnswer answer,
                              QuestionAssessmentPlan assessmentPlan);

    GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                              InterviewSession session,
                                              FinalActionDecision decision,
                                              SafeFollowUpCue safeCue);

    default String fixtureId() {
        return null;
    }
}

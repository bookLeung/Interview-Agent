package com.interviewagent.persistence;

import com.interviewagent.domain.InterviewSession;

public record RecoveredInterview(InterviewSession session, TurnWork activeWork,
                                 PreparationWork activePreparationWork) {
    public RecoveredInterview(InterviewSession session, TurnWork activeWork) {
        this(session, activeWork, null);
    }
}

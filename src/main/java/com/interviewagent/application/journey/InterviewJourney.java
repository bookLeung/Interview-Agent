package com.interviewagent.application.journey;

import com.interviewagent.domain.InterviewSession;
import com.interviewagent.model.contract.v1.ResumeContract;

/** I6 聚合视图。所有可变状态仍保留在既有准备/会话工作记录中，恢复、租约、幂等和审计历史只有一个真相来源。 */
public record InterviewJourney(
        InterviewSession session,
        ResumeContract.Profile candidateProfile,
        InterviewJourneyPhase phase,
        String activeWorkId,
        JourneyFailure failure,
        InterviewTerminalResult terminalResult
) {
}

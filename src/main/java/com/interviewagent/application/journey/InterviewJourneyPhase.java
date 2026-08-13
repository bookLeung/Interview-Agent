package com.interviewagent.application.journey;

/** 仅由 I4/I5 持久化会话检查点推导的候选人可见阶段。 */
public enum InterviewJourneyPhase {
    PREPARING,
    READY_TO_START,
    AWAITING_ANSWER,
    PROCESSING_TURN,
    COMPLETED,
    TERMINATED,
    FAILED
}

package com.interviewagent.domain;

/** Minimal projection passed to a question generator; never contains the full assessment plan. */
public record SafeFollowUpCue(
        QuestionPurpose purpose,
        String capabilityRef,
        SafeFocusDimension focusDimension
) {
}

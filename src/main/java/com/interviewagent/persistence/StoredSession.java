package com.interviewagent.persistence;

import com.interviewagent.domain.InterviewSession;

public record StoredSession(
        InterviewSession session,
        String activeWorkId,
        long lastEventSequence,
        String snapshotHash,
        boolean planRequired,
        String assessmentPolicyVersion
) {
}

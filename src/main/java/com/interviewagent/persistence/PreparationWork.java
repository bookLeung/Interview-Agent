package com.interviewagent.persistence;

import java.time.Instant;
import java.util.List;

/** Recoverable I4 preparation checkpoint. Raw resume text is intentionally absent. */
public record PreparationWork(
        String workId,
        String sessionId,
        PreparationWorkStatus status,
        String profileId,
        int profileVersion,
        String planId,
        int planVersion,
        List<String> topicIds,
        int automaticRetryCount,
        int developerRetryCount,
        int processingFailureCount,
        String lastErrorCategory,
        Instant createdAt,
        Instant updatedAt
) {
    public PreparationWork {
        topicIds = List.copyOf(topicIds);
    }

    public PreparationWork resumeParsed(Instant now) {
        return copy(PreparationWorkStatus.RESUME_PARSED, automaticRetryCount, developerRetryCount,
                processingFailureCount, null, now);
    }

    public PreparationWork automaticRetried(Instant now) {
        if (automaticRetryCount >= 1) {
            throw new StateIntegrityException("preparation automatic retry is already consumed: " + workId);
        }
        return copy(status, automaticRetryCount + 1, developerRetryCount,
                processingFailureCount, lastErrorCategory, now);
    }

    public PreparationWork developerRetried(Instant now) {
        return copy(status, automaticRetryCount, developerRetryCount + 1,
                processingFailureCount, lastErrorCategory, now);
    }

    public PreparationWork failedAttempt(String category, Instant now) {
        return copy(status, automaticRetryCount, developerRetryCount,
                processingFailureCount + 1, category, now);
    }

    public PreparationWork committed(Instant now) {
        return copy(PreparationWorkStatus.COMMITTED, automaticRetryCount, developerRetryCount,
                processingFailureCount, null, now);
    }

    private PreparationWork copy(PreparationWorkStatus nextStatus, int automaticRetries, int developerRetries,
                                 int failures, String errorCategory, Instant now) {
        return new PreparationWork(workId, sessionId, nextStatus, profileId, profileVersion,
                planId, planVersion, topicIds, automaticRetries, developerRetries,
                failures, errorCategory, createdAt, now);
    }
}

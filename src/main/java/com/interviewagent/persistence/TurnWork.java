package com.interviewagent.persistence;

import com.interviewagent.application.InterviewCommandType;
import com.interviewagent.domain.ActionSuggestion;
import com.interviewagent.domain.AnswerEvaluation;
import com.interviewagent.domain.FinalActionDecision;
import com.interviewagent.domain.InterviewAnswer;
import com.interviewagent.domain.InterviewQuestion;

import java.time.Instant;

public record TurnWork(
        String workId,
        String sessionId,
        String questionId,
        long baseSessionVersion,
        InterviewCommandType commandType,
        TurnWorkStatus status,
        InterviewAnswer answer,
        AnswerEvaluation evaluation,
        ActionSuggestion suggestion,
        FinalActionDecision decision,
        InterviewQuestion generatedQuestion,
        String generatedBundleId,
        String generatedAssessmentPlanId,
        String generationOwner,
        Instant generationLeaseUntil,
        long generationEpoch,
        int automaticRetryCount,
        int developerRetryCount,
        int processingFailureCount,
        String lastErrorCategory,
        Instant createdAt,
        Instant updatedAt
) {
    @Deprecated
    public TurnWork evaluated(AnswerEvaluation nextEvaluation, ActionSuggestion ignoredSuggestion, Instant now) {
        return evaluated(nextEvaluation, now);
    }

    public TurnWork evaluated(AnswerEvaluation nextEvaluation, Instant now) {
        return copy(TurnWorkStatus.EVALUATED, nextEvaluation, null, null, null, null, null,
                null, null, generationEpoch, automaticRetryCount, developerRetryCount,
                processingFailureCount, null, now);
    }

    public TurnWork decided(FinalActionDecision nextDecision, Instant now) {
        return copy(TurnWorkStatus.DECIDED, evaluation, ActionSuggestion.systemDerived(nextDecision),
                nextDecision, null, null, null, null, null, generationEpoch,
                automaticRetryCount, developerRetryCount, processingFailureCount, null, now);
    }

    public TurnWork questionGenerationClaimed(String owner, Instant leaseUntil, long epoch, Instant now) {
        return copy(TurnWorkStatus.QUESTION_GENERATING, evaluation, suggestion, decision,
                null, null, null, owner, leaseUntil, epoch, automaticRetryCount,
                developerRetryCount, processingFailureCount, null, now);
    }

    public TurnWork questionGenerated(InterviewQuestion question, String bundleId,
                                      String assessmentPlanId, String owner, long epoch, Instant now) {
        return copy(TurnWorkStatus.QUESTION_GENERATED, evaluation, suggestion, decision,
                question, bundleId, assessmentPlanId, owner, null, epoch,
                automaticRetryCount, developerRetryCount, processingFailureCount, null, now);
    }

    public TurnWork questionGenerationReleased(String owner, long epoch, Instant now) {
        if (!ownsGenerationLease(owner, epoch)) {
            throw new StateIntegrityException("generation lease token does not own work " + workId);
        }
        return copy(TurnWorkStatus.DECIDED, evaluation, suggestion, decision,
                null, null, null, null, null, epoch, automaticRetryCount,
                developerRetryCount, processingFailureCount, lastErrorCategory, now);
    }

    public boolean ownsGenerationLease(String owner, long epoch) {
        return status == TurnWorkStatus.QUESTION_GENERATING
                && generationEpoch == epoch && owner != null && owner.equals(generationOwner);
    }

    public boolean generationLeaseExpired(Instant now) {
        return status == TurnWorkStatus.QUESTION_GENERATING
                && generationLeaseUntil != null && !generationLeaseUntil.isAfter(now);
    }

    public TurnWork automaticRetried(Instant now) {
        if (automaticRetryCount >= 1) {
            throw new StateIntegrityException("automatic retry budget is already consumed: " + workId);
        }
        return copy(status, evaluation, suggestion, decision, generatedQuestion, generatedBundleId,
                generatedAssessmentPlanId, generationOwner, generationLeaseUntil, generationEpoch,
                automaticRetryCount + 1, developerRetryCount, processingFailureCount,
                lastErrorCategory, now);
    }

    public TurnWork retried(Instant now) {
        return copy(status, evaluation, suggestion, decision, generatedQuestion, generatedBundleId,
                generatedAssessmentPlanId, generationOwner, generationLeaseUntil, generationEpoch,
                automaticRetryCount, developerRetryCount + 1, processingFailureCount,
                lastErrorCategory, now);
    }

    public TurnWork failedAttempt(String category, Instant now) {
        return copy(status, evaluation, suggestion, decision, generatedQuestion, generatedBundleId,
                generatedAssessmentPlanId, generationOwner, generationLeaseUntil, generationEpoch,
                automaticRetryCount, developerRetryCount, processingFailureCount + 1, category, now);
    }

    public TurnWork committed(Instant now) {
        return copy(TurnWorkStatus.COMMITTED, evaluation, suggestion, decision, generatedQuestion,
                generatedBundleId, generatedAssessmentPlanId, generationOwner, null, generationEpoch,
                automaticRetryCount, developerRetryCount, processingFailureCount, null, now);
    }

    public TurnWork terminalFailure(String category, Instant now) {
        return copy(TurnWorkStatus.FAILED, evaluation, suggestion, decision, generatedQuestion,
                generatedBundleId, generatedAssessmentPlanId, generationOwner, null, generationEpoch,
                automaticRetryCount, developerRetryCount, processingFailureCount + 1, category, now);
    }

    private TurnWork copy(TurnWorkStatus nextStatus, AnswerEvaluation nextEvaluation,
                          ActionSuggestion nextSuggestion, FinalActionDecision nextDecision,
                          InterviewQuestion nextQuestion, String nextBundleId, String nextPlanId,
                          String nextOwner, Instant nextLeaseUntil, long nextEpoch,
                          int nextAutomaticRetries, int nextDeveloperRetries,
                          int nextFailureCount, String nextError, Instant now) {
        return new TurnWork(workId, sessionId, questionId, baseSessionVersion, commandType,
                nextStatus, answer, nextEvaluation, nextSuggestion, nextDecision, nextQuestion,
                nextBundleId, nextPlanId, nextOwner, nextLeaseUntil, nextEpoch,
                nextAutomaticRetries, nextDeveloperRetries, nextFailureCount, nextError, createdAt, now);
    }
}

package com.interviewagent.persistence;

import com.interviewagent.domain.AnswerSubmissionType;
import com.interviewagent.domain.SessionStatus;
import com.interviewagent.domain.TurnStatus;
import com.interviewagent.application.QuestionBundleIssuer;

import java.time.Clock;

public final class InterviewRecoveryService {
    private final JdbcInterviewStore store;
    private final AuditTrailIntegrityVerifier verifier;
    private final Clock clock;
    private final PersistenceJsonCodec codec = new PersistenceJsonCodec();

    public InterviewRecoveryService(JdbcInterviewStore store, AuditTrailIntegrityVerifier verifier, Clock clock) {
        this.store = store;
        this.verifier = verifier;
        this.clock = clock;
    }

    public RecoveredInterview recover(String sessionId) {
        StoredSession stored = store.findSession(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("session not found: " + sessionId));
        try {
            verifier.verify(stored);
            AssessmentPlanPersistenceVerifier.verify(stored, store, codec);
            if (stored.session().sessionStatus() == SessionStatus.PREPARING) {
                PreparationWork preparationWork = stored.activeWorkId() == null ? null
                        : store.findPreparationWork(stored.activeWorkId())
                        .orElseThrow(() -> new StateIntegrityException("active preparation work is missing"));
                verifyPreparationWork(stored, preparationWork);
                return new RecoveredInterview(stored.session(), null, preparationWork);
            }
            TurnWork work = stored.activeWorkId() == null ? null : store.findTurnWork(stored.activeWorkId())
                    .orElseThrow(() -> new StateIntegrityException("active work is missing"));
            work = recoverExpiredQuestionGeneration(work);
            verifyActiveWork(stored, work);
            return new RecoveredInterview(stored.session(), work);
        } catch (StateIntegrityException | com.interviewagent.domain.DomainRuleViolation exception) {
            store.recordIntegrityIncident(sessionId, exception.getMessage(), clock.instant());
            throw exception;
        }
    }

    private TurnWork recoverExpiredQuestionGeneration(TurnWork work) {
        if (work == null || work.status() != TurnWorkStatus.QUESTION_GENERATING) {
            return work;
        }
        if (work.generationOwner() == null || work.generationOwner().isBlank()
                || work.generationLeaseUntil() == null || work.generationEpoch() <= 0) {
            throw new StateIntegrityException("question-generating work has an incomplete generation lease");
        }
        if (!work.generationLeaseExpired(clock.instant())) {
            return work;
        }
        TurnWork released = work.questionGenerationReleased(
                work.generationOwner(), work.generationEpoch(), clock.instant());
        store.updateTurnWorkIfGenerationLease(released, work.generationOwner(), work.generationEpoch());
        return store.findTurnWork(work.workId())
                .orElseThrow(() -> new StateIntegrityException("active work disappeared during recovery"));
    }

    private void verifyPreparationWork(StoredSession stored, PreparationWork work) {
        if (work == null) {
            throw new StateIntegrityException("PREPARING session has no active preparation work");
        }
        if (!work.sessionId().equals(stored.session().sessionId())
                || !work.workId().equals(stored.activeWorkId())) {
            throw new StateIntegrityException("active preparation work does not match snapshot");
        }
        if (work.status() == PreparationWorkStatus.COMMITTED) {
            throw new StateIntegrityException("committed preparation work cannot remain active");
        }
        if (work.automaticRetryCount() < 0 || work.automaticRetryCount() > 1) {
            throw new StateIntegrityException("preparation automatic retry count is outside 0..1");
        }
        PreparationContext context = store.findPreparationContext(work.sessionId())
                .orElseThrow(() -> new StateIntegrityException("preparation context is missing"));
        if (work.status() == PreparationWorkStatus.RESUME_PARSED
                && (context.resumeProfile() == null || context.resumeContract() == null)) {
            throw new StateIntegrityException("parsed preparation checkpoint has no complete resume contract");
        }
        if (work.status() == PreparationWorkStatus.RESUME_PARSED
                && (!work.profileId().equals(context.resumeProfile().profileId())
                || !context.resumeProfile().equals(context.resumeContract().result()))) {
            throw new StateIntegrityException("parsed preparation contract does not match its work allocation");
        }
        if (work.status() != PreparationWorkStatus.COMMITTED
                && (context.interviewPlan() != null || context.planContract() != null)) {
            throw new StateIntegrityException("uncommitted preparation cannot expose a plan contract");
        }
    }

    private void verifyActiveWork(StoredSession stored, TurnWork work) {
        if (work == null) {
            if (stored.session().sessionStatus() == SessionStatus.IN_PROGRESS
                    && stored.session().turnStatus() == TurnStatus.ANSWER_ACCEPTED) {
                throw new StateIntegrityException("accepted answer has no active work");
            }
            return;
        }
        if (work.status() == TurnWorkStatus.COMMITTED || work.status() == TurnWorkStatus.FAILED) {
            throw new StateIntegrityException("terminal work cannot remain active");
        }
        if (work.automaticRetryCount() < 0 || work.automaticRetryCount() > 1) {
            throw new StateIntegrityException("automatic retry count is outside 0..1");
        }
        if (!work.sessionId().equals(stored.session().sessionId())
                || stored.session().currentQuestion() == null
                || !work.questionId().equals(stored.session().currentQuestion().questionId())) {
            throw new StateIntegrityException("active work does not match current question");
        }
        if (work.answer().submissionType() == AnswerSubmissionType.TEXT
                && stored.session().turnStatus() != TurnStatus.ANSWER_ACCEPTED) {
            throw new StateIntegrityException("text work requires ANSWER_ACCEPTED snapshot");
        }
        if (work.answer().submissionType() == AnswerSubmissionType.SKIPPED
                && stored.session().turnStatus() != TurnStatus.AWAITING_ANSWER) {
            throw new StateIntegrityException("skip work requires AWAITING_ANSWER snapshot until commit");
        }
        if (work.status() == TurnWorkStatus.QUESTION_GENERATED) {
            if (work.generatedQuestion() == null) {
                throw new StateIntegrityException("question-generated work has no question");
            }
            var bundle = store.findQuestionBundle(work.sessionId(), work.generatedQuestion().questionId())
                    .orElseThrow(() -> new StateIntegrityException(
                            "question-generated work has no frozen bundle"));
            QuestionBundleIssuer.verify(bundle, codec);
        }
        if (work.status() == TurnWorkStatus.QUESTION_GENERATING
                && (work.generationOwner() == null || work.generationOwner().isBlank()
                || work.generationLeaseUntil() == null || work.generationEpoch() <= 0)) {
            throw new StateIntegrityException("question-generating work has an incomplete generation lease");
        }
    }
}

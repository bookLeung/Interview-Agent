package com.interviewagent.application;

import com.interviewagent.audit.*;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.gateway.*;
import com.interviewagent.persistence.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

public final class PersistentInterviewApplicationService {
    private static final int MAX_DEVELOPER_RETRIES = 2;
    private static final Duration TURN_OPERATION_BUDGET = Duration.ofSeconds(30);
    // Keep the lease longer than one turn-operation budget. A concurrent waiter
    // must report a retryable busy outcome while the first owner is still live;
    // only an actually stranded/expired owner may be taken over.
    private static final Duration QUESTION_GENERATION_LEASE = Duration.ofSeconds(45);
    private final InterviewEngine engine;
    private final DecisionPolicy decisionPolicy;
    private final QuestionPolicy questionPolicy;
    private final InterviewInvariantChecker invariants;
    private final JdbcInterviewStore store;
    private final PersistenceJsonCodec codec;
    private final AuditTrailIntegrityVerifier integrityVerifier;
    private final TurnProcessingGateway gateway;
    private final TurnFailureInjector failureInjector;
    private final IdentifierGenerator identifiers;
    private final AuditEventFactory eventFactory;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final AutomaticRetryPolicy automaticRetryPolicy;
    private final RetrySleeper retrySleeper;
    private final QuestionBundleIssuer bundleIssuer;
    private final InitialQuestionBundleService initialQuestionBundles;
    private final SafeFollowUpCueResolver cueResolver;
    private final String serviceInstanceId;
    private final ConcurrentHashMap<String, Object> workLocks = new ConcurrentHashMap<>();

    public PersistentInterviewApplicationService(
            InterviewEngine engine,
            DecisionPolicy decisionPolicy,
            QuestionPolicy questionPolicy,
            InterviewInvariantChecker invariants,
            JdbcInterviewStore store,
            PersistenceJsonCodec codec,
            AuditTrailIntegrityVerifier integrityVerifier,
            TurnProcessingGateway gateway,
            TurnFailureInjector failureInjector,
            IdentifierGenerator identifiers,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.engine = engine;
        this.decisionPolicy = decisionPolicy;
        this.questionPolicy = questionPolicy;
        this.invariants = invariants;
        this.store = store;
        this.codec = codec;
        this.integrityVerifier = integrityVerifier;
        this.gateway = gateway;
        this.failureInjector = failureInjector;
        this.identifiers = identifiers;
        this.eventFactory = new AuditEventFactory(clock, identifiers);
        this.clock = clock;
        this.transactions = new TransactionTemplate(transactionManager);
        this.automaticRetryPolicy = new AutomaticRetryPolicy(Duration.ofMillis(100));
        this.retrySleeper = RetrySleeper.THREAD_SLEEPER;
        this.bundleIssuer = new QuestionBundleIssuer(identifiers, clock, codec);
        this.initialQuestionBundles = new InitialQuestionBundleService(
                identifiers, bundleIssuer, store, questionPolicy);
        this.cueResolver = new SafeFollowUpCueResolver();
        this.serviceInstanceId = identifiers.nextId("service-instance");
    }

    public InterviewCommandResult createReady(InterviewCommands.CreateReady command) {
        requireIdempotencyKey(command.idempotencyKey());
        String fingerprint = codec.fingerprint(command);
        return executeWrite(command.sessionId(), () -> {
            Optional<StoredSession> existingSession = store.findSession(command.sessionId());
            if (existingSession.isPresent()) {
                IdempotencyRecord existing = requireMatchingIdempotency(command.sessionId(),
                        InterviewCommandType.CREATE_INTERVIEW, command.idempotencyKey(), fingerprint);
                return replay(existingSession.get(), existing, identifiers.nextId("operation"));
            }
            InterviewSession ready = engine.createReady(command.sessionId(), command.profileId(), command.plan());
            String operationId = identifiers.nextId("operation");
            String correlationId = identifiers.nextId("correlation");
            QuestionBundle initialBundle = initialQuestionBundles.issue(
                    ready, "INITIAL:CREATE_READY:" + command.idempotencyKey());
            List<AuditEventContract> events = events(command.sessionId(), 0, correlationId, null, List.of(
                    draft(AuditEventType.INTERVIEW_CREATED, AuditProducer.APPLICATION_SERVICE,
                            AuditEventStatus.COMMITTED, ReasonCode.NONE, 0, 1, operationId,
                            command.idempotencyKey(), List.of(), List.of(snapshotRef(command.sessionId(), 1)),
                            "interview context created", null),
                    draft(AuditEventType.QUESTION_GENERATED, AuditProducer.QUESTION_GENERATOR,
                            AuditEventStatus.SUCCEEDED, ReasonCode.NONE, 1, 1, operationId,
                            command.idempotencyKey(), List.of(planRef(command.plan())),
                            List.of(questionRef(initialBundle.question()), assessmentPlanRef(initialBundle)),
                            bundleAuditBasis(initialBundle), null),
                    draft(AuditEventType.INTERVIEW_READY, AuditProducer.INTERVIEW_ENGINE,
                            AuditEventStatus.SUCCEEDED, ReasonCode.NONE, 1, 1, operationId,
                            command.idempotencyKey(), List.of(planRef(command.plan())),
                            List.of(snapshotRef(command.sessionId(), 1)), "fixed plan is ready", null)
            ));
            Instant now = clock.instant();
            store.insertSession(ready, null, events.getLast().sequence(), now);
            store.insertQuestionBundle(initialBundle);
            events.forEach(store::appendAuditEvent);
            InterviewCommandResult result = InterviewCommandResult.completed(ready, null);
            store.insertIdempotency(new IdempotencyRecord(command.sessionId(),
                    InterviewCommandType.CREATE_INTERVIEW, command.idempotencyKey(), fingerprint,
                    IdempotencyStatus.COMPLETED, null, codec.write(result), now, now));
            return result;
        });
    }

    public InterviewCommandResult start(InterviewCommands.Start command) {
        return atomicCommand(command.sessionId(), InterviewCommandType.START_INTERVIEW,
                command.idempotencyKey(), codec.fingerprint(command), command.expectedSessionVersion(),
                stored -> {
                    QuestionBundle initialBundle = store.findPreparedInitialQuestionBundle(command.sessionId())
                            .orElseThrow(() -> new StateIntegrityException(
                                    "READY session has no frozen initial question bundle"));
                    bundleIssuer.verify(initialBundle);
                    InterviewQuestion firstQuestion = initialBundle.question();
                    InterviewSession next = engine.start(stored.session(), firstQuestion);
                    String operationId = identifiers.nextId("operation");
                    List<AuditEventDraft> drafts = List.of(
                            draft(AuditEventType.QUESTION_GENERATED, AuditProducer.QUESTION_GENERATOR,
                                    AuditEventStatus.SUCCEEDED, ReasonCode.NONE,
                                    stored.session().sessionVersion(), stored.session().sessionVersion(), operationId,
                                    command.idempotencyKey(), List.of(planRef(stored.session().plan())),
                                    List.of(questionRef(firstQuestion), assessmentPlanRef(initialBundle)),
                                    bundleAuditBasis(initialBundle) + " validated before start",
                                    gateway.fixtureId()),
                            draft(AuditEventType.INTERVIEW_STARTED, AuditProducer.INTERVIEW_ENGINE,
                                    AuditEventStatus.COMMITTED, ReasonCode.NONE,
                                    stored.session().sessionVersion(), next.sessionVersion(), operationId,
                                    command.idempotencyKey(), List.of(snapshotRef(command.sessionId(),
                                            stored.session().sessionVersion())),
                                    List.of(snapshotRef(command.sessionId(), next.sessionVersion())),
                                    "interview started", null),
                            draft(AuditEventType.QUESTION_PRESENTED, AuditProducer.INTERVIEW_ENGINE,
                                    AuditEventStatus.SUCCEEDED, ReasonCode.NONE,
                                    next.sessionVersion(), next.sessionVersion(), operationId,
                                    command.idempotencyKey(),
                                    List.of(questionRef(firstQuestion), assessmentPlanRef(initialBundle)),
                                    List.of(questionRef(firstQuestion), assessmentPlanRef(initialBundle)),
                                    bundleAuditBasis(initialBundle) + " presented after freeze", null)
                    );
                    return new AtomicChange(next, null, drafts);
                });
    }

    public InterviewCommandResult submitAnswer(InterviewCommands.SubmitAnswer command) {
        requireIdempotencyKey(command.idempotencyKey());
        String fingerprint = codec.fingerprint(command);
        PreparedWork prepared = executeWrite(command.sessionId(), () -> prepareTextWork(command, fingerprint));
        if (!prepared.newlyCreated()) {
            return prepared.result();
        }
        return processWork(prepared.workId());
    }

    public InterviewCommandResult skipQuestion(InterviewCommands.SkipQuestion command) {
        requireIdempotencyKey(command.idempotencyKey());
        String fingerprint = codec.fingerprint(command);
        PreparedWork prepared = executeWrite(command.sessionId(), () -> prepareSkipWork(command, fingerprint));
        if (!prepared.newlyCreated()) {
            return prepared.result();
        }
        return processWork(prepared.workId());
    }

    public InterviewCommandResult retryTurn(InterviewCommands.RetryTurn command) {
        requireIdempotencyKey(command.idempotencyKey());
        String fingerprint = codec.fingerprint(command);
        PreparedWork prepared = executeWrite(command.sessionId(), () -> {
            StoredSession stored = verified(command.sessionId());
            Optional<IdempotencyRecord> prior = store.findIdempotency(command.sessionId(),
                    InterviewCommandType.RETRY_TURN, command.idempotencyKey());
            if (prior.isPresent()) {
                validateFingerprint(prior.get(), fingerprint);
                return new PreparedWork(command.workId(), false,
                        replay(stored, prior.get(), identifiers.nextId("operation")));
            }
            requireExpectedVersion(command.expectedSessionVersion(), stored.session());
            if (!Objects.equals(stored.activeWorkId(), command.workId())) {
                throw new DomainRuleViolation("retry must reference the active TurnWork");
            }
            TurnWork work = store.findTurnWork(command.workId())
                    .orElseThrow(() -> new DomainRuleViolation("TurnWork not found"));
            if (work.status() == TurnWorkStatus.COMMITTED || work.status() == TurnWorkStatus.FAILED) {
                throw new DomainRuleViolation("terminal TurnWork cannot be retried");
            }
            boolean joiningLiveGeneration = work.status() == TurnWorkStatus.QUESTION_GENERATING;
            if (!joiningLiveGeneration && work.developerRetryCount() >= MAX_DEVELOPER_RETRIES) {
                throw new DomainRuleViolation("developer retry limit reached");
            }
            Instant now = clock.instant();
            TurnWork retried = joiningLiveGeneration ? work : work.retried(now);
            if (!joiningLiveGeneration) {
                store.updateTurnWork(retried);
            }
            String operationId = identifiers.nextId("operation");
            appendCheckpointEvents(stored, List.of(
                    draft(AuditEventType.OPERATION_RETRIED, AuditProducer.APPLICATION_SERVICE,
                            AuditEventStatus.RETRIED, ReasonCode.NONE,
                            stored.session().sessionVersion(), stored.session().sessionVersion(), operationId,
                            command.idempotencyKey(), List.of(workRef(work.workId())),
                            List.of(workRef(work.workId())), joiningLiveGeneration
                                    ? "joined live question-generation lease"
                                    : "developer retried same TurnWork", null,
                            retried.developerRetryCount(), null)
            ));
            store.insertIdempotency(new IdempotencyRecord(command.sessionId(),
                    InterviewCommandType.RETRY_TURN, command.idempotencyKey(), fingerprint,
                    IdempotencyStatus.IN_PROGRESS, work.workId(), null, now, now));
            InterviewCommandResult result = new InterviewCommandResult(stored.session(), false, work.workId(), false);
            return new PreparedWork(work.workId(), true, result);
        });
        if (!prepared.newlyCreated()) {
            return prepared.result();
        }
        return processWork(prepared.workId());
    }

    public InterviewCommandResult terminate(InterviewCommands.Terminate command) {
        return atomicCommand(command.sessionId(), InterviewCommandType.TERMINATE_INTERVIEW,
                command.idempotencyKey(), codec.fingerprint(command), command.expectedSessionVersion(),
                stored -> {
                    InterviewSession next = engine.terminate(stored.session());
                    String operationId = identifiers.nextId("operation");
                    return new AtomicChange(next, null, List.of(
                            draft(AuditEventType.INTERVIEW_TERMINATED, AuditProducer.INTERVIEW_ENGINE,
                                    AuditEventStatus.COMMITTED, ReasonCode.USER_TERMINATED,
                                    stored.session().sessionVersion(), next.sessionVersion(), operationId,
                                    command.idempotencyKey(), List.of(snapshotRef(command.sessionId(),
                                            stored.session().sessionVersion())),
                                    List.of(snapshotRef(command.sessionId(), next.sessionVersion())),
                                    "candidate terminated interview while awaiting answer", null)
                    ));
                });
    }

    public InterviewSession getCurrentState(String sessionId) {
        return verified(sessionId).session();
    }

    public List<AuditEventContract> getAuditTrail(String sessionId) {
        verified(sessionId);
        return store.listAuditEvents(sessionId);
    }

    private InterviewCommandResult processWork(String workId) {
        Object lock = workLocks.computeIfAbsent(workId, ignored -> new Object());
        synchronized (lock) {
            try {
                OperationDeadline deadline = OperationDeadline.after(clock, TURN_OPERATION_BUDGET);
                TurnWork work = requireWork(workId);
                if (work.status() == TurnWorkStatus.COMMITTED) {
                    return InterviewCommandResult.completed(verified(work.sessionId()).session(), workId);
                }
                if (work.status() == TurnWorkStatus.ACCEPTED) {
                    work = evaluateCheckpoint(work, deadline);
                    failureInjector.check(TurnFailurePoint.AFTER_EVALUATION_CHECKPOINT);
                }
                if (work.status() == TurnWorkStatus.EVALUATED) {
                    work = decisionCheckpoint(work);
                    failureInjector.check(TurnFailurePoint.AFTER_DECISION_CHECKPOINT);
                }
                if ((work.status() == TurnWorkStatus.DECIDED
                        || work.status() == TurnWorkStatus.QUESTION_GENERATING)
                        && !work.decision().endInterview()) {
                    work = questionCheckpoint(work, deadline);
                    failureInjector.check(TurnFailurePoint.AFTER_QUESTION_CHECKPOINT);
                }
                failureInjector.check(TurnFailurePoint.BEFORE_FINAL_COMMIT);
                if (deadline.expired()) {
                    throw new TurnProcessingException("MODEL_TIMEOUT",
                            "turn operation deadline expired before final commit", null);
                }
                InterviewCommandResult result = finalCommit(work);
                workLocks.remove(workId, lock);
                return result;
            } catch (InjectedTurnCrashException exception) {
                throw exception;
            } catch (QuestionGenerationBusyException | StaleQuestionGenerationLeaseException exception) {
                throw exception;
            } catch (SessionVersionConflictException exception) {
                TurnWork current = requireWork(workId);
                if (current.status() == TurnWorkStatus.COMMITTED) {
                    return InterviewCommandResult.completed(verified(current.sessionId()).session(), workId);
                }
                throw exception;
            } catch (TurnProcessingException exception) {
                recordProcessingFailure(workId, exception.errorCategory());
                throw exception;
            } catch (DomainRuleViolation exception) {
                TurnProcessingException wrapped = new TurnProcessingException(
                        "INVALID_MODEL_OUTPUT", "turn output violates deterministic contract", exception);
                recordProcessingFailure(workId, wrapped.errorCategory());
                throw wrapped;
            }
        }
    }

    private TurnWork evaluateCheckpoint(TurnWork work, OperationDeadline deadline) {
        StoredSession stored = verified(work.sessionId());
        EvaluationResult result;
        if (work.answer().submissionType() == AnswerSubmissionType.SKIPPED) {
            result = new EvaluationResult(AnswerEvaluation.skipped());
        } else {
            TurnWork requestedWork = work;
            QuestionAssessmentPlan assessmentPlan = assessmentPlan(stored);
            try {
                result = invokeModelStep(work, ProducerRole.ANSWER_EVALUATOR, deadline,
                        context -> gateway.evaluate(context, stored.session(), requestedWork.answer(), assessmentPlan));
            } catch (RuntimeException exception) {
                if (exception instanceof TurnProcessingException turnProcessingException) {
                    throw turnProcessingException;
                }
                throw new TurnProcessingException("MODEL_PROCESSING_FAILED",
                        "evaluation and suggestion failed", exception);
            }
            validateEvaluation(work.answer(), result, assessmentPlan);
        }
        TurnWork checkpointWork = requireWork(work.workId());
        TurnWork evaluated = checkpointWork.evaluated(result.evaluation(), clock.instant());
        EvaluationResult checkpointResult = result;
        executeWrite(checkpointWork.sessionId(), () -> {
            StoredSession current = verified(checkpointWork.sessionId());
            requireActiveWork(current, checkpointWork.workId());
            store.updateTurnWork(evaluated);
            if (checkpointResult.evaluationContract() != null) {
                store.saveEvaluationContracts(checkpointWork.workId(), checkpointResult.evaluationContract(), null);
            }
            if (checkpointResult.invocation() != null) {
                store.insertModelInvocation(checkpointResult.invocation());
            }
            List<AuditEventDraft> drafts = new ArrayList<>();
            if (checkpointWork.answer().submissionType() != AnswerSubmissionType.SKIPPED) {
                drafts.add(draft(AuditEventType.ANSWER_EVALUATED, AuditProducer.ANSWER_EVALUATOR,
                        AuditEventStatus.SUCCEEDED, ReasonCode.NONE,
                        current.session().sessionVersion(), current.session().sessionVersion(), checkpointWork.workId(), null,
                        List.of(answerRef(checkpointWork.answer())), List.of(evaluationRef(checkpointWork.workId())),
                        "answer evaluation checkpoint saved", gateway.fixtureId()));
            }
            appendCheckpointEvents(current, drafts);
            return null;
        });
        return evaluated;
    }

    private TurnWork decisionCheckpoint(TurnWork work) {
        StoredSession stored = verified(work.sessionId());
        QuestionAssessmentPlan assessmentPlan = assessmentPlan(stored);
        FinalActionDecision decision = decisionPolicy.decide(decisionContext(stored.session()),
                work.evaluation(), assessmentPlan.assessmentMode());
        TurnWork decided = work.decided(decision, clock.instant());
        executeWrite(work.sessionId(), () -> {
            StoredSession current = verified(work.sessionId());
            requireActiveWork(current, work.workId());
            store.updateTurnWork(decided);
            List<AuditEventDraft> drafts = new ArrayList<>();
            drafts.add(draft(AuditEventType.ACTION_DECIDED, AuditProducer.INTERVIEW_ENGINE,
                    AuditEventStatus.SUCCEEDED, decision.overrideReasonCode(),
                    current.session().sessionVersion(), current.session().sessionVersion(), work.workId(), null,
                    List.of(workRef(work.workId())), List.of(workRef(work.workId())),
                    decision.shortDecisionBasis(), null));
            appendCheckpointEvents(current, drafts);
            return null;
        });
        return decided;
    }

    private TurnWork questionCheckpoint(TurnWork work, OperationDeadline deadline) {
        GenerationLease lease = acquireQuestionGenerationLease(work, deadline);
        if (lease.completedWork() != null) {
            return lease.completedWork();
        }
        TurnWork claimed = requireWork(work.workId());
        StoredSession stored = verified(work.sessionId());
        GeneratedQuestionResult result;
        TurnWork requestedWork = claimed;
        QuestionAssessmentPlan currentPlan = assessmentPlan(stored);
        SafeFollowUpCue cue = cueResolver.resolve(work.decision(), work.evaluation(), currentPlan);
        try {
            result = invokeModelStep(claimed, ProducerRole.QUESTION_GENERATOR, deadline,
                    context -> gateway.generateQuestion(context, stored.session(), requestedWork.decision(), cue));
        } catch (RuntimeException exception) {
            releaseQuestionGenerationClaim(work.workId(), lease);
            if (exception instanceof TurnProcessingException turnProcessingException) {
                throw turnProcessingException;
            }
            throw new TurnProcessingException("QUESTION_GENERATION_FAILED", "question generation failed", exception);
        }
        try {
            TopicProgress targetTopic = targetTopic(stored.session(), work.decision());
            QuestionBundle bundle = bundleIssuer.issue(stored.session().sessionId(), work.workId(),
                    result.bundleDraft(),
                    targetTopic.definition().capabilityIds(), QuestionBundleSource.MODEL_DRAFT_VALIDATED,
                    QuestionOriginType.DYNAMIC_MODEL_DRAFT, stored.session().currentQuestion().questionId(),
                    stored.session().plan().planVersion(),
                    Set.copyOf(store.listQuestionFingerprints(stored.session().sessionId())));
            InterviewQuestion question = bundle.question();
            questionPolicy.validateNextQuestion(stored.session(), work.decision(), question);
            TurnWork checkpointWork = requireWork(work.workId());
            TurnWork generated = checkpointWork.questionGenerated(question, bundle.bundleId(),
                    bundle.assessmentPlan().assessmentPlanId(), lease.owner(), lease.epoch(), clock.instant());
            GeneratedQuestionResult checkpointResult = result;
            executeWrite(checkpointWork.sessionId(), () -> {
                StoredSession current = verified(checkpointWork.sessionId());
                store.lockTurnWork(checkpointWork.workId());
                TurnWork fenced = requireWork(checkpointWork.workId());
                if (!fenced.ownsGenerationLease(lease.owner(), lease.epoch())) {
                    throw new StaleQuestionGenerationLeaseException(
                            "question generation lease was superseded before checkpoint");
                }
                requireActiveWork(current, checkpointWork.workId());
                store.insertQuestionBundle(bundle);
                if (!store.updateTurnWorkIfGenerationLease(generated, lease.owner(), lease.epoch())) {
                    throw new StaleQuestionGenerationLeaseException(
                            "question generation lease was fenced during checkpoint");
                }
                if (checkpointResult.contract() != null) {
                    store.saveQuestionContract(checkpointWork.workId(), checkpointResult.contract());
                }
                if (checkpointResult.invocation() != null) {
                    store.insertModelInvocation(checkpointResult.invocation());
                }
                appendCheckpointEvents(current, List.of(
                        draft(AuditEventType.QUESTION_GENERATED, AuditProducer.QUESTION_GENERATOR,
                                AuditEventStatus.SUCCEEDED, ReasonCode.NONE,
                                current.session().sessionVersion(), current.session().sessionVersion(),
                                checkpointWork.workId(), null, List.of(workRef(checkpointWork.workId())),
                                List.of(questionRef(question), assessmentPlanRef(bundle)),
                                bundleAuditBasis(bundle), gateway.fixtureId())
                ));
                return null;
            });
            return generated;
        } catch (RuntimeException exception) {
            releaseQuestionGenerationClaim(work.workId(), lease);
            throw exception;
        }
    }

    private GenerationLease acquireQuestionGenerationLease(TurnWork work, OperationDeadline deadline) {
        while (true) {
            TurnWork current = requireWork(work.workId());
            if (current.status() == TurnWorkStatus.QUESTION_GENERATED
                    || current.status() == TurnWorkStatus.COMMITTED) {
                return GenerationLease.completed(current);
            }
            if (current.status() == TurnWorkStatus.DECIDED) {
                Instant now = clock.instant();
                Instant leaseUntil = now.plus(QUESTION_GENERATION_LEASE);
                boolean won = executeWrite(current.sessionId(), () -> {
                    StoredSession stored = verified(current.sessionId());
                    requireActiveWork(stored, current.workId());
                    return store.claimQuestionGeneration(current.workId(), serviceInstanceId,
                            current.generationEpoch(), leaseUntil, now);
                });
                if (won) {
                    return GenerationLease.acquired(serviceInstanceId,
                            current.generationEpoch() + 1, leaseUntil);
                }
                continue;
            }
            if (current.status() != TurnWorkStatus.QUESTION_GENERATING) {
                throw new StateIntegrityException("unexpected TurnWork status while awaiting question: "
                        + current.status());
            }
            Instant now = clock.instant();
            if (current.generationLeaseExpired(now)) {
                Instant leaseUntil = now.plus(QUESTION_GENERATION_LEASE);
                boolean won = executeWrite(current.sessionId(), () -> {
                    StoredSession stored = verified(current.sessionId());
                    requireActiveWork(stored, current.workId());
                    return store.takeoverExpiredQuestionGeneration(current.workId(), serviceInstanceId,
                            current.generationEpoch(), leaseUntil, now);
                });
                if (won) {
                    return GenerationLease.acquired(serviceInstanceId,
                            current.generationEpoch() + 1, leaseUntil);
                }
                continue;
            }
            if (deadline.expired()) {
                throw new QuestionGenerationBusyException(
                        "question generation is owned by another live lease until "
                                + current.generationLeaseUntil());
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new QuestionGenerationBusyException(
                        "interrupted while awaiting another question-generation owner");
            }
        }
    }

    private void releaseQuestionGenerationClaim(String workId, GenerationLease lease) {
        if (lease.completedWork() != null) {
            return;
        }
        executeWrite(null, () -> {
            store.lockTurnWork(workId);
            TurnWork current = requireWork(workId);
            if (!current.ownsGenerationLease(lease.owner(), lease.epoch())) {
                return null;
            }
            TurnWork released = current.questionGenerationReleased(
                    lease.owner(), lease.epoch(), clock.instant());
            store.updateTurnWorkIfGenerationLease(released, lease.owner(), lease.epoch());
            return null;
        });
    }

    private <T> T invokeModelStep(TurnWork original, ProducerRole role, OperationDeadline deadline,
                                  java.util.function.Function<TurnProcessingContext, T> invocation) {
        TurnWork current = requireWork(original.workId());
        try {
            return invocation.apply(modelContext(current, role, deadline));
        } catch (ModelGatewayException firstFailure) {
            Duration backoff = retryBackoff(firstFailure.category(), current.workId());
            RetryDecision decision = automaticRetryPolicy.decide(firstFailure.category(),
                    current.automaticRetryCount() >= 1, backoff, deadline);
            if (!decision.shouldRetry()) {
                throw turnFailure(firstFailure);
            }
            consumeAutomaticRetry(current, firstFailure.category());
            if (!decision.delay().isZero()) {
                retrySleeper.sleep(decision.delay());
            }
            if (deadline.expired()) {
                throw new TurnProcessingException("MODEL_TIMEOUT",
                        "turn operation deadline expired before automatic retry", null);
            }
            TurnWork retried = requireWork(current.workId());
            try {
                return invocation.apply(modelContext(retried, role, deadline));
            } catch (ModelGatewayException finalFailure) {
                throw turnFailure(finalFailure);
            }
        }
    }

    private TurnProcessingContext modelContext(TurnWork work, ProducerRole role, OperationDeadline deadline) {
        return new TurnProcessingContext(work.sessionId(), work.workId(), deadline,
                store.nextModelAttemptIndex(work.workId(), role));
    }

    private void consumeAutomaticRetry(TurnWork work, ModelErrorCategory category) {
        executeWrite(work.sessionId(), () -> {
            StoredSession stored = verified(work.sessionId());
            requireActiveWork(stored, work.workId());
            TurnWork current = requireWork(work.workId());
            TurnWork retried = current.automaticRetried(clock.instant());
            store.updateTurnWork(retried);
            appendCheckpointEvents(stored, List.of(draft(AuditEventType.OPERATION_RETRIED,
                    AuditProducer.APPLICATION_SERVICE, AuditEventStatus.RETRIED,
                    category == ModelErrorCategory.MODEL_TIMEOUT ? ReasonCode.MODEL_TIMEOUT
                            : ReasonCode.MODEL_OUTPUT_INVALID,
                    stored.session().sessionVersion(), stored.session().sessionVersion(), work.workId(), null,
                    List.of(workRef(work.workId())), List.of(workRef(work.workId())),
                    "one persisted automatic model retry consumed", null, 1, category.name())));
            return null;
        });
    }

    private TurnProcessingException turnFailure(ModelGatewayException failure) {
        return new TurnProcessingException(failure.category().name(), "model processing failed", failure);
    }

    private Duration retryBackoff(ModelErrorCategory category, String workId) {
        if (category != ModelErrorCategory.MODEL_RATE_LIMITED) {
            return Duration.ZERO;
        }
        int jitter = Math.floorMod(workId.hashCode(), 151);
        return Duration.ofMillis(100L + jitter);
    }

    private InterviewCommandResult finalCommit(TurnWork work) {
        return executeWrite(work.sessionId(), () -> {
            StoredSession stored = verified(work.sessionId());
            TurnWork currentWork = requireWork(work.workId());
            if (currentWork.status() == TurnWorkStatus.COMMITTED) {
                return InterviewCommandResult.completed(stored.session(), currentWork.workId());
            }
            requireActiveWork(stored, work.workId());
            if (currentWork.status() != TurnWorkStatus.DECIDED
                    && currentWork.status() != TurnWorkStatus.QUESTION_GENERATED) {
                throw new StateIntegrityException("TurnWork is not ready for final commit");
            }
            InterviewSession next = currentWork.answer().submissionType() == AnswerSubmissionType.SKIPPED
                    ? engine.skip(stored.session(), currentWork.answer().answerId(), currentWork.questionId(),
                    currentWork.generatedQuestion())
                    : engine.resolveAcceptedAnswer(stored.session(), currentWork.evaluation(),
                    currentWork.generatedQuestion());
            String operationId = currentWork.workId();
            List<AuditEventDraft> drafts = new ArrayList<>();
            if (currentWork.answer().submissionType() == AnswerSubmissionType.SKIPPED) {
                drafts.add(draft(AuditEventType.QUESTION_SKIPPED, AuditProducer.INTERVIEW_ENGINE,
                        AuditEventStatus.COMMITTED, ReasonCode.SKIPPED_BY_CANDIDATE,
                        stored.session().sessionVersion(), stored.session().sessionVersion(), operationId, null,
                        List.of(questionRef(stored.session().currentQuestion())), List.of(answerRef(currentWork.answer())),
                        "candidate skipped current question", null));
            }
            if (currentWork.decision().closeCurrentTopic()) {
                drafts.add(draft(AuditEventType.TOPIC_CLOSED, AuditProducer.INTERVIEW_ENGINE,
                        AuditEventStatus.SUCCEEDED, currentWork.decision().overrideReasonCode(),
                        stored.session().sessionVersion(), stored.session().sessionVersion(), operationId, null,
                        List.of(topicRef(stored.session().currentTopic())),
                        List.of(topicRef(stored.session().currentTopic())), "topic outcome projected", null));
            }
            drafts.add(draft(AuditEventType.TURN_COMMITTED, AuditProducer.INTERVIEW_ENGINE,
                    AuditEventStatus.COMMITTED, currentWork.decision().overrideReasonCode(),
                    stored.session().sessionVersion(), next.sessionVersion(), operationId, null,
                    List.of(workRef(currentWork.workId()), snapshotRef(stored.session().sessionId(),
                            stored.session().sessionVersion())),
                    List.of(snapshotRef(next.sessionId(), next.sessionVersion())), "turn committed atomically", null));
            if (next.sessionStatus() == SessionStatus.IN_PROGRESS) {
                drafts.add(draft(AuditEventType.QUESTION_PRESENTED, AuditProducer.INTERVIEW_ENGINE,
                        AuditEventStatus.SUCCEEDED, ReasonCode.NONE, next.sessionVersion(), next.sessionVersion(),
                        operationId, null, List.of(questionRef(next.currentQuestion())),
                        List.of(questionRef(next.currentQuestion())), "next question presented", null));
            } else if (next.sessionStatus() == SessionStatus.COMPLETED) {
                drafts.add(draft(AuditEventType.INTERVIEW_COMPLETED, AuditProducer.INTERVIEW_ENGINE,
                        AuditEventStatus.COMMITTED, currentWork.decision().overrideReasonCode(),
                        next.sessionVersion(), next.sessionVersion(), operationId, null,
                        List.of(snapshotRef(next.sessionId(), next.sessionVersion())),
                        List.of(snapshotRef(next.sessionId(), next.sessionVersion())), "interview completed", null));
            }
            List<AuditEventContract> events = events(next.sessionId(), stored.lastEventSequence(),
                    currentWork.workId(), null, drafts);
            Instant now = clock.instant();
            store.updateSession(next.sessionId(), stored.session().sessionVersion(), next, null,
                    events.getLast().sequence(), now);
            events.forEach(store::appendAuditEvent);
            store.updateTurnWork(currentWork.committed(now));
            InterviewCommandResult result = InterviewCommandResult.completed(next, currentWork.workId());
            store.completeIdempotencyByWork(currentWork.workId(), result, now);
            return result;
        });
    }

    private void recordProcessingFailure(String workId, String category) {
        TurnWork original = requireWork(workId);
        executeWrite(original.sessionId(), () -> {
            StoredSession stored = verified(original.sessionId());
            requireActiveWork(stored, workId);
            TurnWork current = requireWork(workId);
            Instant now = clock.instant();
            ReasonCode failureReason = ModelErrorCategory.MODEL_TIMEOUT.name().equals(category)
                    ? ReasonCode.MODEL_TIMEOUT : ReasonCode.MODEL_OUTPUT_INVALID;
            List<AuditEventDraft> drafts = new ArrayList<>();
            drafts.add(draft(AuditEventType.OPERATION_FAILED, AuditProducer.APPLICATION_SERVICE,
                    AuditEventStatus.FAILED, failureReason,
                    stored.session().sessionVersion(), stored.session().sessionVersion(), workId, null,
                    List.of(workRef(workId)), List.of(workRef(workId)), "turn processing failed", null,
                    current.developerRetryCount(), category));
            if (current.developerRetryCount() >= MAX_DEVELOPER_RETRIES) {
                InterviewSession failed = engine.markFailedAfterRetryExhaustion(stored.session());
                TurnWork terminal = current.terminalFailure(category, now);
                drafts.add(draft(AuditEventType.INTERVIEW_FAILED, AuditProducer.INTERVIEW_ENGINE,
                        AuditEventStatus.COMMITTED, failureReason,
                        stored.session().sessionVersion(), failed.sessionVersion(), workId, null,
                        List.of(workRef(workId)), List.of(snapshotRef(failed.sessionId(), failed.sessionVersion())),
                        "retry budget exhausted", null, current.developerRetryCount(), category));
                List<AuditEventContract> events = events(failed.sessionId(), stored.lastEventSequence(), workId,
                        null, drafts);
                store.updateSession(failed.sessionId(), stored.session().sessionVersion(), failed, null,
                        events.getLast().sequence(), now);
                events.forEach(store::appendAuditEvent);
                store.updateTurnWork(terminal);
                store.completeIdempotencyByWork(workId, InterviewCommandResult.completed(failed, workId), now);
            } else {
                store.updateTurnWork(current.failedAttempt(category, now));
                appendCheckpointEvents(stored, drafts);
            }
            return null;
        });
    }

    private PreparedWork prepareTextWork(InterviewCommands.SubmitAnswer command, String fingerprint) {
        StoredSession stored = verified(command.sessionId());
        Optional<IdempotencyRecord> prior = store.findIdempotency(command.sessionId(),
                InterviewCommandType.SUBMIT_ANSWER, command.idempotencyKey());
        if (prior.isPresent()) {
            validateFingerprint(prior.get(), fingerprint);
            return new PreparedWork(prior.get().workId(), false,
                    replay(stored, prior.get(), identifiers.nextId("operation")));
        }
        requireExpectedVersion(command.expectedSessionVersion(), stored.session());
        store.findTurnWorkBySessionAndQuestion(command.sessionId(), command.questionId()).ifPresent(work -> {
            throw new DomainRuleViolation("current question already has a TurnWork");
        });
        InterviewSession accepted = engine.acceptAnswer(stored.session(), command.answerId(),
                command.questionId(), command.answerText());
        String workId = identifiers.nextId("work");
        Instant now = clock.instant();
        TurnWork work = new TurnWork(workId, command.sessionId(), command.questionId(),
                accepted.sessionVersion(), InterviewCommandType.SUBMIT_ANSWER, TurnWorkStatus.ACCEPTED,
                accepted.pendingAnswer(), null, null, null, null, null, null,
                null, null, 0,
                0, 0, 0, null, now, now);
        String operationId = workId;
        List<AuditEventContract> events = events(command.sessionId(), stored.lastEventSequence(), workId, null,
                List.of(draft(AuditEventType.ANSWER_ACCEPTED, AuditProducer.INTERVIEW_ENGINE,
                        AuditEventStatus.COMMITTED, ReasonCode.NONE,
                        stored.session().sessionVersion(), accepted.sessionVersion(), operationId,
                        command.idempotencyKey(), List.of(questionRef(stored.session().currentQuestion())),
                        List.of(answerRef(work.answer()), workRef(workId)), "immutable answer accepted", null)));
        store.updateSession(command.sessionId(), stored.session().sessionVersion(), accepted, workId,
                events.getLast().sequence(), now);
        events.forEach(store::appendAuditEvent);
        store.insertTurnWork(work);
        store.insertIdempotency(new IdempotencyRecord(command.sessionId(), InterviewCommandType.SUBMIT_ANSWER,
                command.idempotencyKey(), fingerprint, IdempotencyStatus.IN_PROGRESS, workId, null, now, now));
        return new PreparedWork(workId, true, InterviewCommandResult.inProgress(accepted, workId));
    }

    private PreparedWork prepareSkipWork(InterviewCommands.SkipQuestion command, String fingerprint) {
        StoredSession stored = verified(command.sessionId());
        Optional<IdempotencyRecord> prior = store.findIdempotency(command.sessionId(),
                InterviewCommandType.SKIP_QUESTION, command.idempotencyKey());
        if (prior.isPresent()) {
            validateFingerprint(prior.get(), fingerprint);
            return new PreparedWork(prior.get().workId(), false,
                    replay(stored, prior.get(), identifiers.nextId("operation")));
        }
        requireExpectedVersion(command.expectedSessionVersion(), stored.session());
        if (stored.session().turnStatus() != TurnStatus.AWAITING_ANSWER
                || !stored.session().currentQuestion().questionId().equals(command.questionId())) {
            throw new DomainRuleViolation("skip must reference the current awaiting question");
        }
        store.findTurnWorkBySessionAndQuestion(command.sessionId(), command.questionId()).ifPresent(work -> {
            throw new DomainRuleViolation("current question already has a TurnWork");
        });
        String workId = identifiers.nextId("work");
        Instant now = clock.instant();
        TurnWork work = new TurnWork(workId, command.sessionId(), command.questionId(),
                stored.session().sessionVersion(), InterviewCommandType.SKIP_QUESTION, TurnWorkStatus.ACCEPTED,
                InterviewAnswer.skipped(command.answerId(), command.questionId()), null, null, null, null,
                null, null, null, null, 0, 0, 0, 0, null, now, now);
        String operationId = workId;
        List<AuditEventContract> events = events(command.sessionId(), stored.lastEventSequence(), workId, null,
                List.of(draft(AuditEventType.ANSWER_ACCEPTED, AuditProducer.INTERVIEW_ENGINE,
                        AuditEventStatus.STARTED, ReasonCode.SKIPPED_BY_CANDIDATE,
                        stored.session().sessionVersion(), stored.session().sessionVersion(), operationId,
                        command.idempotencyKey(), List.of(questionRef(stored.session().currentQuestion())),
                        List.of(workRef(workId)), "skip work accepted without moving business cursor", null)));
        store.updateSession(command.sessionId(), stored.session().sessionVersion(), stored.session(), workId,
                events.getLast().sequence(), now);
        events.forEach(store::appendAuditEvent);
        store.insertTurnWork(work);
        store.insertIdempotency(new IdempotencyRecord(command.sessionId(), InterviewCommandType.SKIP_QUESTION,
                command.idempotencyKey(), fingerprint, IdempotencyStatus.IN_PROGRESS, workId, null, now, now));
        return new PreparedWork(workId, true, InterviewCommandResult.inProgress(stored.session(), workId));
    }

    private InterviewCommandResult atomicCommand(String sessionId, InterviewCommandType commandType,
                                                 String idempotencyKey, String fingerprint, long expectedVersion,
                                                 java.util.function.Function<StoredSession, AtomicChange> changeFactory) {
        requireIdempotencyKey(idempotencyKey);
        return executeWrite(sessionId, () -> {
            StoredSession stored = verified(sessionId);
            Optional<IdempotencyRecord> prior = store.findIdempotency(sessionId, commandType, idempotencyKey);
            if (prior.isPresent()) {
                validateFingerprint(prior.get(), fingerprint);
                return replay(stored, prior.get(), identifiers.nextId("operation"));
            }
            requireExpectedVersion(expectedVersion, stored.session());
            AtomicChange change = changeFactory.apply(stored);
            List<AuditEventContract> events = events(sessionId, stored.lastEventSequence(),
                    identifiers.nextId("correlation"), null, change.events());
            Instant now = clock.instant();
            store.updateSession(sessionId, stored.session().sessionVersion(), change.session(),
                    change.activeWorkId(), events.getLast().sequence(), now);
            events.forEach(store::appendAuditEvent);
            InterviewCommandResult result = InterviewCommandResult.completed(change.session(), change.activeWorkId());
            store.insertIdempotency(new IdempotencyRecord(sessionId, commandType, idempotencyKey, fingerprint,
                    IdempotencyStatus.COMPLETED, change.activeWorkId(), codec.write(result), now, now));
            return result;
        });
    }

    private InterviewCommandResult replay(StoredSession stored, IdempotencyRecord record, String operationId) {
        InterviewCommandResult result = record.status() == IdempotencyStatus.COMPLETED
                ? store.readCommandResult(record.responseJson()).asReplay()
                : new InterviewCommandResult(stored.session(), true, record.workId(), false);
        appendCheckpointEvents(stored, List.of(
                draft(AuditEventType.IDEMPOTENT_REPLAY_RETURNED, AuditProducer.APPLICATION_SERVICE,
                        AuditEventStatus.REPLAYED, ReasonCode.NONE,
                        stored.session().sessionVersion(), stored.session().sessionVersion(), operationId,
                        record.idempotencyKey(), List.of(), List.of(snapshotRef(stored.session().sessionId(),
                                stored.session().sessionVersion())), "existing idempotent result returned", null)
        ));
        return result;
    }

    private long appendCheckpointEvents(StoredSession stored, List<AuditEventDraft> drafts) {
        if (drafts.isEmpty()) {
            return stored.lastEventSequence();
        }
        store.lockSession(stored.session().sessionId());
        StoredSession locked = store.findSession(stored.session().sessionId())
                .orElseThrow(() -> new StateIntegrityException("session disappeared while appending audit"));
        List<AuditEventContract> events = events(locked.session().sessionId(), locked.lastEventSequence(),
                identifiers.nextId("correlation"), null, drafts);
        events.forEach(store::appendAuditEvent);
        store.updateAuditSequence(locked.session().sessionId(), locked.session().sessionVersion(),
                events.getLast().sequence(), clock.instant());
        return events.getLast().sequence();
    }

    private List<AuditEventContract> events(String sessionId, long lastSequence, String correlationId,
                                            String causationId, List<AuditEventDraft> drafts) {
        List<AuditEventContract> events = new ArrayList<>();
        long sequence = lastSequence;
        for (AuditEventDraft draft : drafts) {
            events.add(eventFactory.create(sessionId, ++sequence, correlationId, causationId, draft));
        }
        return List.copyOf(events);
    }

    private StoredSession verified(String sessionId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            return transactions.execute(status -> verifiedLocked(sessionId));
        }
        return verifiedLocked(sessionId);
    }

    private StoredSession verifiedLocked(String sessionId) {
        store.lockSession(sessionId);
        StoredSession stored = store.findSession(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("session not found: " + sessionId));
        try {
            integrityVerifier.verify(stored);
            AssessmentPlanPersistenceVerifier.verify(stored, store, codec);
        } catch (DomainRuleViolation | StateIntegrityException exception) {
            StateIntegrityException failure = exception instanceof StateIntegrityException stateIntegrityException
                    ? stateIntegrityException
                    : new StateIntegrityException("snapshot violates domain invariants: " + exception.getMessage());
            store.recordIntegrityIncident(sessionId, failure.getMessage(), clock.instant());
            throw failure;
        }
        return stored;
    }

    private <T> T executeWrite(String sessionId, Supplier<T> action) {
        try {
            return transactions.execute(status -> action.get());
        } catch (StateIntegrityException exception) {
            if (sessionId != null && store.findSession(sessionId).isPresent()) {
                store.recordIntegrityIncident(sessionId, exception.getMessage(), clock.instant());
            }
            throw exception;
        } catch (OptimisticSnapshotLockException exception) {
            InterviewSession current = store.findSession(sessionId).orElseThrow().session();
            throw new SessionVersionConflictException(-1, current);
        }
    }

    private TurnWork requireWork(String workId) {
        return store.findTurnWork(workId).orElseThrow(() -> new DomainRuleViolation("TurnWork not found: " + workId));
    }

    private void requireActiveWork(StoredSession stored, String workId) {
        if (!Objects.equals(stored.activeWorkId(), workId)) {
            throw new StateIntegrityException("snapshot active work does not match " + workId);
        }
    }

    private void requireExpectedVersion(long expected, InterviewSession current) {
        if (expected != current.sessionVersion()) {
            throw new SessionVersionConflictException(expected, current);
        }
    }

    private IdempotencyRecord requireMatchingIdempotency(String sessionId, InterviewCommandType type,
                                                         String key, String fingerprint) {
        IdempotencyRecord record = store.findIdempotency(sessionId, type, key)
                .orElseThrow(() -> new IdempotencyConflictException("session already exists with another create key"));
        validateFingerprint(record, fingerprint);
        return record;
    }

    private void validateFingerprint(IdempotencyRecord record, String fingerprint) {
        if (!record.requestFingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException("idempotency key was reused with different input");
        }
    }

    private void requireIdempotencyKey(String key) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw new IllegalArgumentException("idempotency key must contain 1..64 characters");
        }
    }

    private void validateEvaluation(InterviewAnswer answer,
                                    EvaluationResult result,
                                    QuestionAssessmentPlan assessmentPlan) {
        if (result == null || result.evaluation() == null) {
            throw new TurnProcessingException("INVALID_MODEL_OUTPUT", "evaluation result is incomplete", null);
        }
        if (result.evaluation().answerStatus() == AnswerStatus.SKIPPED) {
            throw new TurnProcessingException("INVALID_MODEL_OUTPUT", "text answer cannot be SKIPPED", null);
        }
        result.evaluation().evidence().forEach(evidence -> {
            if (!answer.answerText().contains(evidence.quote())) {
                throw new TurnProcessingException("INVALID_MODEL_OUTPUT", "evidence is not in accepted answer", null);
            }
        });
        Set<String> requiredIds = assessmentPlan.requiredCriteria().stream()
                .map(AssessmentCriterion::criterionId).collect(java.util.stream.Collectors.toSet());
        if (assessmentPlan.assessmentMode() == AssessmentMode.LEGACY_UNPLANNED
                && !result.evaluation().missingRequiredPoints().isEmpty()) {
            throw new TurnProcessingException("INVALID_MODEL_OUTPUT",
                    "legacy unplanned evaluation cannot create missing required points", null);
        }
        result.evaluation().missingRequiredPoints().forEach(point -> {
            if (point.requirementRef() == null || !requiredIds.contains(point.requirementRef())) {
                throw new TurnProcessingException("INVALID_MODEL_OUTPUT",
                        "missing required point does not resolve to frozen criterion", null);
            }
        });
    }

    private QuestionAssessmentPlan assessmentPlan(StoredSession stored) {
        return AssessmentPlanPersistenceVerifier.currentPlan(stored, store, codec);
    }

    private TopicProgress targetTopic(InterviewSession session, FinalActionDecision decision) {
        if (decision.topicDirective() == TopicDirective.CONTINUE_CURRENT) {
            return session.currentTopic();
        }
        return session.topics().stream()
                .filter(topic -> topic.definition().topicId().equals(decision.nextTopicId()))
                .findFirst().orElseThrow(() -> new DomainRuleViolation("decided next topic is missing"));
    }

    private DecisionContext decisionContext(InterviewSession session) {
        TopicProgress next = session.topics().stream().filter(topic -> !topic.started()).findFirst().orElse(null);
        int unstarted = Math.toIntExact(session.topics().stream().filter(topic -> !topic.started()).count());
        return new DecisionContext(session.currentTopic().difficulty(), session.currentTopic().followUpCount(),
                session.totalQuestionCount(), unstarted, session.currentTopic().simplifyUsed(),
                session.currentTopic().consecutiveOffTopicCount(),
                next == null ? null : next.definition().topicId(),
                next == null ? null : next.definition().initialDifficulty());
    }

    private AuditEventDraft draft(AuditEventType type, AuditProducer producer, AuditEventStatus status,
                                  ReasonCode reasonCode, long before, long after, String operationId,
                                  String idempotencyKey, List<ContractRef> inputs, List<ContractRef> outputs,
                                  String basis, String fixtureId) {
        return draft(type, producer, status, reasonCode, before, after, operationId, idempotencyKey,
                inputs, outputs, basis, fixtureId, 0, null);
    }

    private AuditEventDraft draft(AuditEventType type, AuditProducer producer, AuditEventStatus status,
                                  ReasonCode reasonCode, long before, long after, String operationId,
                                  String idempotencyKey, List<ContractRef> inputs, List<ContractRef> outputs,
                                  String basis, String fixtureId, int retryIndex, String errorCategory) {
        return new AuditEventDraft(type, producer, status, reasonCode, before, after, operationId,
                idempotencyKey, inputs, outputs, retryIndex, errorCategory, 0, basis, fixtureId);
    }

    private ContractRef snapshotRef(String sessionId, long version) {
        return new ContractRef(ContractRef.RefType.SNAPSHOT, sessionId, Math.toIntExact(version));
    }

    private ContractRef planRef(InterviewPlanDefinition plan) {
        return new ContractRef(ContractRef.RefType.PLAN, plan.planId(), plan.planVersion());
    }

    private ContractRef questionRef(InterviewQuestion question) {
        return new ContractRef(ContractRef.RefType.QUESTION, question.questionId(), null);
    }

    private ContractRef assessmentPlanRef(QuestionBundle bundle) {
        return new ContractRef(ContractRef.RefType.ASSESSMENT_PLAN,
                bundle.assessmentPlan().assessmentPlanId(), bundle.assessmentPlan().planVersion());
    }

    private String bundleAuditBasis(QuestionBundle bundle) {
        return "question bundle frozen hash=" + bundle.canonicalSha256()
                + " requiredCount=" + bundle.assessmentPlan().requiredCriteria().size()
                + " optionalCount=" + bundle.assessmentPlan().optionalDepthPoints().size()
                + " origin=" + bundle.assessmentPlan().originType()
                + " originRef=" + bundle.assessmentPlan().originRef()
                + " policyVersion=" + bundle.assessmentPlan().assessmentPolicyVersion()
                + " planVersion=" + bundle.assessmentPlan().planVersion();
    }

    private ContractRef answerRef(InterviewAnswer answer) {
        return new ContractRef(ContractRef.RefType.ANSWER, answer.answerId(), null);
    }

    private ContractRef workRef(String workId) {
        return new ContractRef(ContractRef.RefType.TURN_WORK, workId, null);
    }

    private ContractRef evaluationRef(String workId) {
        return new ContractRef(ContractRef.RefType.EVALUATION, "evaluation-" + workId, null);
    }

    private ContractRef topicRef(TopicProgress topic) {
        return new ContractRef(ContractRef.RefType.TOPIC, topic.definition().topicId(), null);
    }

    private record PreparedWork(String workId, boolean newlyCreated, InterviewCommandResult result) {
    }

    private record GenerationLease(String owner, long epoch, Instant leaseUntil, TurnWork completedWork) {
        private static GenerationLease acquired(String owner, long epoch, Instant leaseUntil) {
            return new GenerationLease(owner, epoch, leaseUntil, null);
        }

        private static GenerationLease completed(TurnWork work) {
            return new GenerationLease(null, work.generationEpoch(), null, work);
        }
    }

    private record AtomicChange(InterviewSession session, String activeWorkId,
                                List<AuditEventDraft> events) {
    }
}

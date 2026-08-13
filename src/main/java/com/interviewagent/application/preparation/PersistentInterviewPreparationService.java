package com.interviewagent.application.preparation;

import com.interviewagent.adapter.input.LanguageHintDetector;
import com.interviewagent.adapter.input.ResumeSanitizer;
import com.interviewagent.application.IdempotencyConflictException;
import com.interviewagent.application.IdentifierGenerator;
import com.interviewagent.application.InterviewCommandType;
import com.interviewagent.application.RetrySleeper;
import com.interviewagent.application.QuestionBundleIssuer;
import com.interviewagent.application.InitialQuestionBundleService;
import com.interviewagent.application.SessionVersionConflictException;
import com.interviewagent.audit.*;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import com.interviewagent.model.gateway.*;
import com.interviewagent.persistence.*;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/** I4 PREPARING -> READY orchestration with durable step checkpoints. */
public final class PersistentInterviewPreparationService {
    private static final Duration PREPARATION_OPERATION_BUDGET = Duration.ofSeconds(60);
    private static final int MAX_JD_LENGTH = 20_000;

    private final InterviewEngine engine;
    private final InterviewInvariantChecker invariants;
    private final JdbcInterviewStore store;
    private final PersistenceJsonCodec codec;
    private final AuditTrailIntegrityVerifier integrityVerifier;
    private final PreparationProcessingGateway gateway;
    private final ResumeSanitizer sanitizer;
    private final LanguageHintDetector languageDetector;
    private final CapabilityCatalog catalog;
    private final IdentifierGenerator identifiers;
    private final AuditEventFactory eventFactory;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final AutomaticRetryPolicy automaticRetryPolicy = new AutomaticRetryPolicy(Duration.ofMillis(100));
    private final RetrySleeper retrySleeper;
    private final QuestionBundleIssuer bundleIssuer;
    private final QuestionPolicy questionPolicy = new QuestionPolicy();
    private final InitialQuestionBundleService initialQuestionBundles;
    private final ConcurrentHashMap<String, Object> workLocks = new ConcurrentHashMap<>();

    public PersistentInterviewPreparationService(
            InterviewEngine engine,
            InterviewInvariantChecker invariants,
            JdbcInterviewStore store,
            PersistenceJsonCodec codec,
            AuditTrailIntegrityVerifier integrityVerifier,
            PreparationProcessingGateway gateway,
            ResumeSanitizer sanitizer,
            LanguageHintDetector languageDetector,
            CapabilityCatalog catalog,
            IdentifierGenerator identifiers,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this(engine, invariants, store, codec, integrityVerifier, gateway, sanitizer, languageDetector,
                catalog, identifiers, clock, transactionManager, RetrySleeper.THREAD_SLEEPER);
    }

    PersistentInterviewPreparationService(
            InterviewEngine engine,
            InterviewInvariantChecker invariants,
            JdbcInterviewStore store,
            PersistenceJsonCodec codec,
            AuditTrailIntegrityVerifier integrityVerifier,
            PreparationProcessingGateway gateway,
            ResumeSanitizer sanitizer,
            LanguageHintDetector languageDetector,
            CapabilityCatalog catalog,
            IdentifierGenerator identifiers,
            Clock clock,
            PlatformTransactionManager transactionManager,
            RetrySleeper retrySleeper) {
        this.engine = Objects.requireNonNull(engine, "engine");
        this.invariants = Objects.requireNonNull(invariants, "invariants");
        this.store = Objects.requireNonNull(store, "store");
        this.codec = Objects.requireNonNull(codec, "codec");
        this.integrityVerifier = Objects.requireNonNull(integrityVerifier, "integrityVerifier");
        this.gateway = Objects.requireNonNull(gateway, "gateway");
        this.sanitizer = Objects.requireNonNull(sanitizer, "sanitizer");
        this.languageDetector = Objects.requireNonNull(languageDetector, "languageDetector");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.identifiers = Objects.requireNonNull(identifiers, "identifiers");
        this.eventFactory = new AuditEventFactory(clock, identifiers);
        this.clock = Objects.requireNonNull(clock, "clock");
        this.transactions = new TransactionTemplate(transactionManager);
        this.retrySleeper = Objects.requireNonNull(retrySleeper, "retrySleeper");
        this.bundleIssuer = new QuestionBundleIssuer(identifiers, clock, codec);
        this.initialQuestionBundles = new InitialQuestionBundleService(
                identifiers, bundleIssuer, store, questionPolicy);
    }

    public PreparationCommandResult create(PreparationCommands.CreateInterview command) {
        requireId(command.sessionId(), "sessionId");
        requireId(command.idempotencyKey(), "idempotencyKey");
        if (command.jdText() != null && command.jdText().length() > MAX_JD_LENGTH) {
            throw new IllegalArgumentException("JD text exceeds 20000 characters");
        }
        String sanitizedResume = sanitizer.sanitize(command.resumeText());
        String sanitizedJd = command.jdText() == null || command.jdText().isBlank()
                ? null : sanitizer.sanitize(command.jdText());
        LanguageHint language = languageDetector.detect(sanitizedResume);
        String fingerprint = codec.fingerprint(command);

        CreatedPreparation created = executeWrite(command.sessionId(), () -> {
            Optional<StoredSession> existing = store.findSession(command.sessionId());
            if (existing.isPresent()) {
                IdempotencyRecord idempotency = requireMatchingIdempotency(command.sessionId(),
                        InterviewCommandType.CREATE_INTERVIEW, command.idempotencyKey(), fingerprint);
                return new CreatedPreparation(null, replay(existing.get(), idempotency));
            }
            Instant now = clock.instant();
            InterviewSession preparing = engine.createPreparing(command.sessionId());
            String workId = identifiers.nextId("preparation");
            PreparationWork work = new PreparationWork(
                    workId, command.sessionId(), PreparationWorkStatus.INPUT_ACCEPTED,
                    identifiers.nextId("profile"), 1, identifiers.nextId("plan"), 1,
                    List.of(identifiers.nextId("topic"), identifiers.nextId("topic"),
                            identifiers.nextId("topic"), identifiers.nextId("topic"), identifiers.nextId("topic")),
                    0, 0, 0, null, now, now);
            String correlationId = identifiers.nextId("correlation");
            List<AuditEventContract> events = events(command.sessionId(), 0, correlationId, null, List.of(
                    draft(AuditEventType.INTERVIEW_CREATED, AuditProducer.APPLICATION_SERVICE,
                            AuditEventStatus.COMMITTED, ReasonCode.NONE, 0, 1, workId,
                            command.idempotencyKey(), List.of(), List.of(snapshotRef(command.sessionId(), 1)),
                            "interview preparation context created", null, 0, null),
                    draft(AuditEventType.RESUME_SANITIZED, AuditProducer.RESUME_SANITIZER,
                            AuditEventStatus.SUCCEEDED, ReasonCode.NONE, 1, 1, workId,
                            command.idempotencyKey(), List.of(), List.of(sanitizedRef(workId)),
                            "deterministic resume sanitization completed", null, 0, null),
                    draft(AuditEventType.RESUME_PARSE_STARTED, AuditProducer.RESUME_PARSER,
                            AuditEventStatus.STARTED, ReasonCode.NONE, 1, 1, workId,
                            command.idempotencyKey(), List.of(sanitizedRef(workId)), List.of(),
                            "resume parsing started", gateway.fixtureId(), 0, null)
            ));
            store.insertSession(preparing, workId, events.getLast().sequence(), now);
            store.insertPreparationContext(new PreparationContext(command.sessionId(), sanitizedResume,
                    sanitizedJd, language, catalog.catalogVersion(), null, null, null, null, now, now));
            store.insertPreparationWork(work);
            events.forEach(store::appendAuditEvent);
            PreparationCommandResult result = new PreparationCommandResult(preparing, workId, false, false);
            store.insertIdempotency(new IdempotencyRecord(command.sessionId(),
                    InterviewCommandType.CREATE_INTERVIEW, command.idempotencyKey(), fingerprint,
                    IdempotencyStatus.IN_PROGRESS, workId, null, now, now));
            return new CreatedPreparation(workId, result);
        });
        return created.workId() == null ? created.result() : process(created.workId());
    }

    public PreparationCommandResult retry(PreparationCommands.RetryPreparation command) {
        requireId(command.sessionId(), "sessionId");
        requireId(command.workId(), "workId");
        requireId(command.idempotencyKey(), "idempotencyKey");
        if (command.expectedSessionVersion() < 1) {
            throw new IllegalArgumentException("expectedSessionVersion must be positive");
        }
        String fingerprint = codec.fingerprint(command);
        CreatedPreparation prepared = executeWrite(command.sessionId(), () -> {
            StoredSession stored = verified(command.sessionId());
            Optional<IdempotencyRecord> prior = store.findIdempotency(command.sessionId(),
                    InterviewCommandType.RETRY_PREPARATION, command.idempotencyKey());
            if (prior.isPresent()) {
                validateFingerprint(prior.get(), fingerprint);
                return new CreatedPreparation(null, replay(stored, prior.get()));
            }
            if (stored.session().sessionVersion() != command.expectedSessionVersion()) {
                throw new SessionVersionConflictException(command.expectedSessionVersion(), stored.session());
            }
            if (stored.session().sessionStatus() != SessionStatus.PREPARING
                    || !Objects.equals(stored.activeWorkId(), command.workId())) {
                throw new DomainRuleViolation("retry must reference the active preparation work");
            }
            PreparationWork work = requireWork(command.workId());
            if (work.status() == PreparationWorkStatus.COMMITTED) {
                throw new DomainRuleViolation("committed preparation work cannot be retried");
            }
            Instant now = clock.instant();
            PreparationWork retried = work.developerRetried(now);
            store.updatePreparationWork(retried);
            List<AuditEventDraft> drafts = new ArrayList<>();
            drafts.add(draft(AuditEventType.OPERATION_RETRIED, AuditProducer.APPLICATION_SERVICE,
                    AuditEventStatus.RETRIED, ReasonCode.NONE, stored.session().sessionVersion(),
                    stored.session().sessionVersion(), work.workId(), command.idempotencyKey(),
                    List.of(workRef(work.workId())), List.of(workRef(work.workId())),
                    "developer retried preparation from durable checkpoint", null,
                    retried.developerRetryCount(), null));
            drafts.add(stepStarted(work, command.idempotencyKey(), stored.session().sessionVersion()));
            appendEvents(stored, drafts);
            store.insertIdempotency(new IdempotencyRecord(command.sessionId(),
                    InterviewCommandType.RETRY_PREPARATION, command.idempotencyKey(), fingerprint,
                    IdempotencyStatus.IN_PROGRESS, work.workId(), null, now, now));
            return new CreatedPreparation(work.workId(),
                    new PreparationCommandResult(stored.session(), work.workId(), false, false));
        });
        return prepared.workId() == null ? prepared.result() : process(prepared.workId());
    }

    public PreparationCommandResult current(String sessionId) {
        StoredSession stored = verified(sessionId);
        return new PreparationCommandResult(stored.session(), stored.activeWorkId(),
                stored.session().sessionStatus() == SessionStatus.READY, false);
    }

    private PreparationCommandResult process(String workId) {
        Object lock = workLocks.computeIfAbsent(workId, ignored -> new Object());
        synchronized (lock) {
            OperationDeadline deadline = OperationDeadline.after(clock, PREPARATION_OPERATION_BUDGET);
            try {
                PreparationWork work = requireWork(workId);
                if (work.status() == PreparationWorkStatus.INPUT_ACCEPTED) {
                    work = parseCheckpoint(work, deadline);
                }
                if (work.status() == PreparationWorkStatus.RESUME_PARSED) {
                    return planAndCommit(work, deadline);
                }
                if (work.status() == PreparationWorkStatus.COMMITTED) {
                    return completedResult(work).asReplay();
                }
                throw new StateIntegrityException("unknown preparation checkpoint");
            } catch (PreparationProcessingException exception) {
                recordFailure(workId, exception.errorCategory());
                throw exception;
            } catch (ModelGatewayException exception) {
                recordFailure(workId, exception.category().name());
                throw failure(exception);
            } catch (DomainRuleViolation exception) {
                recordFailure(workId, ModelErrorCategory.INVALID_MODEL_OUTPUT.name());
                throw new PreparationProcessingException(ModelErrorCategory.INVALID_MODEL_OUTPUT.name(),
                        "preparation output violates deterministic policy", exception);
            } finally {
                workLocks.remove(workId, lock);
            }
        }
    }

    private PreparationWork parseCheckpoint(PreparationWork work, OperationDeadline deadline) {
        PreparationContext fixed = requireContext(work.sessionId());
        ResumeContract.Input input = new ResumeContract.Input(fixed.sanitizedResumeText(),
                fixed.languageHint(), fixed.capabilityCatalogVersion());
        PreparationProcessingResult.ResumeParsed parsed = invokeModelStep(work, ProducerRole.RESUME_PARSER,
                deadline, context -> gateway.parseResume(context, input, catalog));
        PreparationWork current = requireWork(work.workId());
        PreparationWork checkpoint = current.resumeParsed(clock.instant());
        try {
            executeWrite(work.sessionId(), () -> {
                StoredSession stored = verified(work.sessionId());
                requireActive(stored, work.workId());
                store.savePreparationProfile(work.sessionId(), parsed.contract(), clock.instant());
                store.updatePreparationWork(checkpoint);
                store.insertModelInvocation(parsed.invocation());
                appendEvents(stored, List.of(
                        draft(AuditEventType.RESUME_PARSE_SUCCEEDED, AuditProducer.RESUME_PARSER,
                                AuditEventStatus.SUCCEEDED, ReasonCode.NONE, stored.session().sessionVersion(),
                                stored.session().sessionVersion(), work.workId(), null,
                                List.of(sanitizedRef(work.workId())),
                                List.of(profileRef(parsed.profile())), "validated resume profile checkpoint saved",
                                gateway.fixtureId(), parsed.invocation().metadata().attemptIndex(), null),
                        draft(AuditEventType.PLAN_GENERATION_STARTED, AuditProducer.PLANNER,
                                AuditEventStatus.STARTED, ReasonCode.NONE, stored.session().sessionVersion(),
                                stored.session().sessionVersion(), work.workId(), null,
                                List.of(profileRef(parsed.profile()), catalogRef()), List.of(),
                                "interview plan generation started", gateway.fixtureId(), 0, null)
                ));
                return null;
            });
        } catch (RuntimeException exception) {
            preserveOrphanInvocation(parsed.invocation(), exception);
            throw exception;
        }
        return checkpoint;
    }

    private PreparationCommandResult planAndCommit(PreparationWork work, OperationDeadline deadline) {
        PreparationContext fixed = requireContext(work.sessionId());
        ResumeContract.Profile profile = Objects.requireNonNull(fixed.resumeProfile(),
                "parsed profile checkpoint is required");
        PlanContract.Input input = planInput(profile, fixed.sanitizedJdText());
        PreparationProcessingResult.PlanGenerated generated = invokeModelStep(work, ProducerRole.PLANNER,
                deadline, context -> gateway.generatePlan(context, input, profile, catalog));
        if (deadline.expired()) {
            preserveOrphanInvocation(generated.invocation(), null);
            throw new PreparationProcessingException(ModelErrorCategory.MODEL_TIMEOUT.name(),
                    "preparation deadline expired before READY commit", null);
        }
        try {
            return executeWrite(work.sessionId(), () -> {
                StoredSession stored = verified(work.sessionId());
                requireActive(stored, work.workId());
                InterviewSession ready = engine.completePreparation(stored.session(), profile.profileId(),
                        generated.domainPlan());
                invariants.requireValid(ready);
                Instant now = clock.instant();
                PreparationWork committed = requireWork(work.workId()).committed(now);
                QuestionBundle initialBundle = initialQuestionBundles.issue(
                        ready, "INITIAL:PREPARATION:" + work.workId());
                List<AuditEventContract> events = events(work.sessionId(), stored.lastEventSequence(),
                        work.workId(), null, List.of(
                                draft(AuditEventType.PLAN_GENERATION_SUCCEEDED, AuditProducer.PLANNER,
                                        AuditEventStatus.SUCCEEDED, ReasonCode.NONE,
                                        stored.session().sessionVersion(), stored.session().sessionVersion(),
                                        work.workId(), null, List.of(profileRef(profile), catalogRef()),
                                        List.of(planRef(generated.plan())), "validated five-topic plan saved",
                                        gateway.fixtureId(), generated.invocation().metadata().attemptIndex(), null),
                                draft(AuditEventType.QUESTION_GENERATED, AuditProducer.QUESTION_GENERATOR,
                                        AuditEventStatus.SUCCEEDED, ReasonCode.NONE,
                                        stored.session().sessionVersion(), stored.session().sessionVersion(),
                                        work.workId(), null, List.of(planRef(generated.plan())),
                                        List.of(questionRef(initialBundle.question()),
                                                assessmentPlanRef(initialBundle)),
                                        bundleAuditBasis(initialBundle), null, 0, null),
                                draft(AuditEventType.INTERVIEW_READY, AuditProducer.INTERVIEW_ENGINE,
                                        AuditEventStatus.COMMITTED, ReasonCode.NONE,
                                        stored.session().sessionVersion(), ready.sessionVersion(), work.workId(), null,
                                        List.of(profileRef(profile), planRef(generated.plan())),
                                        List.of(snapshotRef(ready.sessionId(), ready.sessionVersion())),
                                        "profile and plan committed atomically", null, 0, null)
                        ));
                store.savePreparationPlan(work.sessionId(), generated.contract(), now);
                store.insertModelInvocation(generated.invocation());
                store.updatePreparationWork(committed);
                store.updateSession(ready.sessionId(), stored.session().sessionVersion(), ready, null,
                        events.getLast().sequence(), now);
                store.insertQuestionBundle(initialBundle);
                events.forEach(store::appendAuditEvent);
                PreparationCommandResult result = new PreparationCommandResult(ready, work.workId(), true, false);
                store.completeIdempotencyResponseByWork(work.workId(), result, now);
                return result;
            });
        } catch (RuntimeException exception) {
            preserveOrphanInvocation(generated.invocation(), exception);
            throw exception;
        }
    }

    private <T> T invokeModelStep(PreparationWork original, ProducerRole role, OperationDeadline deadline,
                                  Function<PreparationProcessingContext, T> invocation) {
        PreparationWork current = requireWork(original.workId());
        try {
            return invocation.apply(modelContext(current, role, deadline));
        } catch (ModelGatewayException firstFailure) {
            Duration backoff = retryBackoff(firstFailure.category(), current.workId());
            RetryDecision retry = automaticRetryPolicy.decide(firstFailure.category(),
                    current.automaticRetryCount() >= 1, backoff, deadline);
            if (!retry.shouldRetry()) {
                throw firstFailure;
            }
            consumeAutomaticRetry(current, firstFailure.category());
            if (!retry.delay().isZero()) {
                retrySleeper.sleep(retry.delay());
            }
            if (deadline.expired()) {
                throw new PreparationProcessingException(ModelErrorCategory.MODEL_TIMEOUT.name(),
                        "preparation deadline expired before automatic retry", null);
            }
            PreparationWork retried = requireWork(current.workId());
            return invocation.apply(modelContext(retried, role, deadline));
        }
    }

    private void consumeAutomaticRetry(PreparationWork work, ModelErrorCategory category) {
        executeWrite(work.sessionId(), () -> {
            StoredSession stored = verified(work.sessionId());
            requireActive(stored, work.workId());
            PreparationWork retried = requireWork(work.workId()).automaticRetried(clock.instant());
            store.updatePreparationWork(retried);
            appendEvents(stored, List.of(draft(AuditEventType.OPERATION_RETRIED,
                    AuditProducer.APPLICATION_SERVICE, AuditEventStatus.RETRIED,
                    reason(category), stored.session().sessionVersion(), stored.session().sessionVersion(),
                    work.workId(), null, List.of(workRef(work.workId())), List.of(workRef(work.workId())),
                    "one persisted preparation automatic retry consumed", null, 1, category.name())));
            return null;
        });
    }

    private void recordFailure(String workId, String category) {
        PreparationWork original = requireWork(workId);
        executeWrite(original.sessionId(), () -> {
            StoredSession stored = verified(original.sessionId());
            requireActive(stored, workId);
            PreparationWork current = requireWork(workId);
            store.updatePreparationWork(current.failedAttempt(category, clock.instant()));
            AuditEventType stepFailure = current.status() == PreparationWorkStatus.INPUT_ACCEPTED
                    ? AuditEventType.RESUME_PARSE_FAILED : AuditEventType.PLAN_GENERATION_FAILED;
            AuditProducer producer = current.status() == PreparationWorkStatus.INPUT_ACCEPTED
                    ? AuditProducer.RESUME_PARSER : AuditProducer.PLANNER;
            appendEvents(stored, List.of(
                    draft(stepFailure, producer, AuditEventStatus.FAILED,
                            reason(category), stored.session().sessionVersion(), stored.session().sessionVersion(),
                            workId, null, List.of(workRef(workId)), List.of(),
                            "preparation step failed without advancing session state", gateway.fixtureId(),
                            current.developerRetryCount(), category),
                    draft(AuditEventType.OPERATION_FAILED, AuditProducer.APPLICATION_SERVICE,
                            AuditEventStatus.FAILED, reason(category), stored.session().sessionVersion(),
                            stored.session().sessionVersion(), workId, null,
                            List.of(workRef(workId)), List.of(workRef(workId)),
                            "preparation remains retryable at current checkpoint", null,
                            current.developerRetryCount(), category)
            ));
            return null;
        });
    }

    private PreparationProcessingContext modelContext(PreparationWork work, ProducerRole role,
                                                       OperationDeadline deadline) {
        List<ContractRef> refs = role == ProducerRole.RESUME_PARSER
                ? List.of(sanitizedRef(work.workId()))
                : List.of(new ContractRef(ContractRef.RefType.RESUME_PROFILE,
                work.profileId(), work.profileVersion()), catalogRef());
        return new PreparationProcessingContext(work.sessionId(), work.workId(), deadline,
                store.nextModelAttemptIndex(work.workId(), role), work.profileId(), work.profileVersion(),
                work.planId(), work.planVersion(), work.topicIds(), refs);
    }

    private PlanContract.Input planInput(ResumeContract.Profile profile, String sanitizedJd) {
        Map<TopicSourceType, Integer> withInternship = new EnumMap<>(TopicSourceType.class);
        withInternship.put(TopicSourceType.INTERNSHIP, 2);
        withInternship.put(TopicSourceType.PROJECT, 2);
        withInternship.put(TopicSourceType.INDEPENDENT_FOUNDATION, 1);
        Map<TopicSourceType, Integer> withoutInternship = new EnumMap<>(TopicSourceType.class);
        withoutInternship.put(TopicSourceType.PROJECT, 3);
        withoutInternship.put(TopicSourceType.INDEPENDENT_FOUNDATION, 2);
        return new PlanContract.Input(profileRef(profile), sanitizedJd,
                new PlanContract.CapabilityCatalogView(catalog.catalogVersion(), catalog.scope(),
                        catalog.nodes().stream().map(CapabilityCatalog.CapabilityNode::id).toList()),
                new PlanContract.PlanningPolicy(5, withInternship, withoutInternship,
                        List.of(Difficulty.BASIC, Difficulty.INTERMEDIATE, Difficulty.ADVANCED),
                        List.of(TopicSourceType.INTERNSHIP, TopicSourceType.PROJECT,
                                TopicSourceType.EXPERIENCE_RELATED_FOUNDATION,
                                TopicSourceType.INDEPENDENT_FOUNDATION)));
    }

    private String bounded(String value, int maxLength, String fallback) {
        String safe = value == null || value.isBlank() ? fallback : value.strip();
        return safe.substring(0, Math.min(safe.length(), maxLength));
    }

    private PreparationCommandResult replay(StoredSession stored, IdempotencyRecord record) {
        appendEvents(stored, List.of(draft(AuditEventType.IDEMPOTENT_REPLAY_RETURNED,
                AuditProducer.APPLICATION_SERVICE, AuditEventStatus.REPLAYED, ReasonCode.NONE,
                stored.session().sessionVersion(), stored.session().sessionVersion(), record.workId(),
                record.idempotencyKey(), List.of(), List.of(),
                "preparation command replayed from persisted idempotency state", null, 0, null)));
        if (record.status() == IdempotencyStatus.COMPLETED && record.responseJson() != null) {
            return codec.read(record.responseJson(), PreparationCommandResult.class).asReplay();
        }
        return new PreparationCommandResult(stored.session(), record.workId(), false, true);
    }

    private PreparationCommandResult completedResult(PreparationWork work) {
        InterviewSession session = verified(work.sessionId()).session();
        return new PreparationCommandResult(session, work.workId(), true, false);
    }

    private AuditEventDraft stepStarted(PreparationWork work, String idempotencyKey, long version) {
        boolean parsing = work.status() == PreparationWorkStatus.INPUT_ACCEPTED;
        return draft(parsing ? AuditEventType.RESUME_PARSE_STARTED : AuditEventType.PLAN_GENERATION_STARTED,
                parsing ? AuditProducer.RESUME_PARSER : AuditProducer.PLANNER,
                AuditEventStatus.STARTED, ReasonCode.NONE, version, version, work.workId(), idempotencyKey,
                parsing ? List.of(sanitizedRef(work.workId()))
                        : List.of(new ContractRef(ContractRef.RefType.RESUME_PROFILE,
                        work.profileId(), work.profileVersion()), catalogRef()),
                List.of(), parsing ? "resume parsing restarted" : "plan generation restarted",
                gateway.fixtureId(), work.developerRetryCount(), null);
    }

    private void appendEvents(StoredSession stored, List<AuditEventDraft> drafts) {
        List<AuditEventContract> events = events(stored.session().sessionId(), stored.lastEventSequence(),
                identifiers.nextId("correlation"), null, drafts);
        store.updateAuditSequence(stored.session().sessionId(), stored.session().sessionVersion(),
                events.getLast().sequence(), clock.instant());
        events.forEach(store::appendAuditEvent);
    }

    private List<AuditEventContract> events(String sessionId, long priorSequence, String correlationId,
                                            String causationId, List<AuditEventDraft> drafts) {
        List<AuditEventContract> events = new ArrayList<>();
        long sequence = priorSequence;
        for (AuditEventDraft draft : drafts) {
            events.add(eventFactory.create(sessionId, ++sequence, correlationId, causationId, draft));
        }
        return events;
    }

    private AuditEventDraft draft(AuditEventType type, AuditProducer producer, AuditEventStatus status,
                                  ReasonCode reasonCode, long before, long after, String operationId,
                                  String idempotencyKey, List<ContractRef> inputs, List<ContractRef> outputs,
                                  String basis, String fixtureId, int retryIndex, String errorCategory) {
        return new AuditEventDraft(type, producer, status, reasonCode, before, after, operationId,
                idempotencyKey, inputs, outputs, retryIndex, errorCategory, 0, basis, fixtureId);
    }

    private StoredSession verified(String sessionId) {
        StoredSession stored = store.findSession(sessionId)
                .orElseThrow(() -> new IllegalArgumentException("session not found: " + sessionId));
        integrityVerifier.verify(stored);
        AssessmentPlanPersistenceVerifier.verify(stored, store, codec);
        return stored;
    }

    private PreparationWork requireWork(String workId) {
        return store.findPreparationWork(workId)
                .orElseThrow(() -> new DomainRuleViolation("preparation work not found: " + workId));
    }

    private PreparationContext requireContext(String sessionId) {
        PreparationContext context = store.findPreparationContext(sessionId)
                .orElseThrow(() -> new StateIntegrityException("preparation context not found: " + sessionId));
        if (!catalog.catalogVersion().equals(context.capabilityCatalogVersion())) {
            String details = "preparation capability catalog version mismatch: fixed="
                    + context.capabilityCatalogVersion() + ", runtime=" + catalog.catalogVersion();
            store.recordIntegrityIncident(sessionId, details, clock.instant());
            throw new StateIntegrityException(details);
        }
        return context;
    }

    private void requireActive(StoredSession stored, String workId) {
        if (stored.session().sessionStatus() != SessionStatus.PREPARING
                || !Objects.equals(stored.activeWorkId(), workId)) {
            throw new StateIntegrityException("snapshot active preparation work does not match " + workId);
        }
    }

    private IdempotencyRecord requireMatchingIdempotency(String sessionId, InterviewCommandType type,
                                                         String key, String fingerprint) {
        IdempotencyRecord record = store.findIdempotency(sessionId, type, key)
                .orElseThrow(() -> new IdempotencyConflictException(
                        "session already exists with another create key"));
        validateFingerprint(record, fingerprint);
        return record;
    }

    private void validateFingerprint(IdempotencyRecord record, String fingerprint) {
        if (!record.requestFingerprint().equals(fingerprint)) {
            throw new IdempotencyConflictException("idempotency key was reused with different input");
        }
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

    private void preserveOrphanInvocation(ModelInvocationRecord invocation, RuntimeException originalFailure) {
        try {
            if (!store.modelInvocationExists(invocation.invocationId())) {
                store.insertModelInvocation(invocation);
            }
        } catch (RuntimeException recordingFailure) {
            if (originalFailure != null) {
                originalFailure.addSuppressed(recordingFailure);
            } else {
                throw recordingFailure;
            }
        }
    }

    private PreparationProcessingException failure(ModelGatewayException exception) {
        return new PreparationProcessingException(exception.category().name(),
                "preparation model processing failed", exception);
    }

    private Duration retryBackoff(ModelErrorCategory category, String workId) {
        if (category != ModelErrorCategory.MODEL_RATE_LIMITED) {
            return Duration.ZERO;
        }
        return Duration.ofMillis(100L + Math.floorMod(workId.hashCode(), 151));
    }

    private ReasonCode reason(ModelErrorCategory category) {
        return category == ModelErrorCategory.MODEL_TIMEOUT
                ? ReasonCode.MODEL_TIMEOUT : ReasonCode.MODEL_OUTPUT_INVALID;
    }

    private ReasonCode reason(String category) {
        return ModelErrorCategory.MODEL_TIMEOUT.name().equals(category)
                ? ReasonCode.MODEL_TIMEOUT : ReasonCode.MODEL_OUTPUT_INVALID;
    }

    private ContractRef sanitizedRef(String workId) {
        return new ContractRef(ContractRef.RefType.SNAPSHOT, workId, 1);
    }

    private ContractRef snapshotRef(String sessionId, long version) {
        return new ContractRef(ContractRef.RefType.SNAPSHOT, sessionId, Math.toIntExact(version));
    }

    private ContractRef profileRef(ResumeContract.Profile profile) {
        return new ContractRef(ContractRef.RefType.RESUME_PROFILE,
                profile.profileId(), profile.profileVersion());
    }

    private ContractRef planRef(PlanContract.InterviewPlan plan) {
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

    private ContractRef catalogRef() {
        return new ContractRef(ContractRef.RefType.SNAPSHOT,
                "catalog-" + catalog.catalogVersion(), 1);
    }

    private ContractRef workRef(String workId) {
        return new ContractRef(ContractRef.RefType.TURN_WORK, workId, null);
    }

    private void requireId(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 64) {
            throw new IllegalArgumentException(field + " must contain 1..64 characters");
        }
    }

    private record CreatedPreparation(String workId, PreparationCommandResult result) {
    }
}

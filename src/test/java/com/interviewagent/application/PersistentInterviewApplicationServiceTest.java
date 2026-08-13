package com.interviewagent.application;

import com.interviewagent.audit.AuditEventContract;
import com.interviewagent.audit.AuditEventType;
import com.interviewagent.domain.*;
import com.interviewagent.persistence.*;
import com.interviewagent.model.gateway.ModelErrorCategory;
import com.interviewagent.model.gateway.ModelGatewayException;
import com.interviewagent.model.gateway.ModelInvocationMetadata;
import com.interviewagent.model.gateway.ModelInvocationRecord;
import com.interviewagent.model.gateway.ModelTokenUsage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PersistentInterviewApplicationServiceTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-07-19T08:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path tempDirectory;

    private TestRig openRig;

    @AfterEach
    void closeDatabase() {
        if (openRig != null) {
            openRig.shutdown();
        }
    }

    @Test
    void firstQuestionIsFrozenAsBundleBeforeStartAndStartAcceptsNoExternalQuestion() {
        TestRig rig = rig("frozen-first", "frozen-first", new TestGateway(false), TurnFailureInjector.NONE);
        InterviewCommandResult ready = rig.service.createReady(new InterviewCommands.CreateReady(
                TestRig.SESSION_ID, "profile-001", plan(), "idem-create"));

        QuestionBundle frozen = rig.store.findPreparedInitialQuestionBundle(TestRig.SESSION_ID).orElseThrow();
        AuditEventContract frozenEvent = rig.service.getAuditTrail(TestRig.SESSION_ID).stream()
                .filter(event -> event.eventType() == AuditEventType.QUESTION_GENERATED)
                .findFirst().orElseThrow();
        assertThat(ready.session().currentQuestion()).isNull();
        assertThat(frozen.assessmentPlan().assessmentMode()).isEqualTo(AssessmentMode.FROZEN_PLAN);
        assertThat(frozen.assessmentPlan().requiredCriteria()).isNotEmpty();
        assertThat(frozenEvent.outputRefs()).anyMatch(ref ->
                ref.type() == com.interviewagent.model.contract.v1.ContractRef.RefType.ASSESSMENT_PLAN
                        && ref.id().equals(frozen.assessmentPlan().assessmentPlanId())
                        && ref.version().equals(frozen.assessmentPlan().planVersion()));
        assertThat(frozenEvent.shortBasis()).contains(
                        "hash=" + frozen.canonicalSha256(), "requiredCount=", "origin=INITIAL_TOPIC_PLAN",
                        "policyVersion=1", "planVersion=" + frozen.assessmentPlan().planVersion())
                .doesNotContain(frozen.assessmentPlan().requiredCriteria().getFirst().description());
        assertThat(java.util.Arrays.stream(InterviewCommands.Start.class.getRecordComponents())
                .map(java.lang.reflect.RecordComponent::getName))
                .doesNotContain("firstQuestion");

        InterviewSession started = rig.service.start(new InterviewCommands.Start(
                TestRig.SESSION_ID, ready.session().sessionVersion(), "idem-start")).session();

        assertThat(started.currentQuestion()).isEqualTo(frozen.question());
        assertThat(frozen.frozenAt()).isBeforeOrEqualTo(CLOCK.instant());
        List<AuditEventContract> afterStart = rig.service.getAuditTrail(TestRig.SESSION_ID);
        long generatedSequence = afterStart.stream()
                .filter(event -> event.eventType() == AuditEventType.QUESTION_GENERATED)
                .mapToLong(AuditEventContract::sequence).min().orElseThrow();
        long presentedSequence = afterStart.stream()
                .filter(event -> event.eventType() == AuditEventType.QUESTION_PRESENTED)
                .mapToLong(AuditEventContract::sequence).findFirst().orElseThrow();
        assertThat(generatedSequence).isLessThan(presentedSequence);
    }

    @Test
    void newReadySessionCannotStartAfterItsRequiredInitialBundleIsDeleted() {
        TestGateway gateway = new TestGateway(false);
        TestRig rig = rig("missing-ready-bundle", "missing-ready-bundle", gateway, TurnFailureInjector.NONE);
        InterviewSession ready = rig.service.createReady(new InterviewCommands.CreateReady(
                TestRig.SESSION_ID, "profile-001", plan(), "idem-create")).session();
        new JdbcTemplate(rig.dataSource).update("DELETE FROM question_bundle WHERE session_id=?",
                TestRig.SESSION_ID);

        assertThatThrownBy(() -> rig.service.start(new InterviewCommands.Start(
                TestRig.SESSION_ID, ready.sessionVersion(), "idem-start")))
                .isInstanceOf(StateIntegrityException.class)
                .hasMessageContaining("plan-required READY session");
        assertThat(rig.store.countRows("state_integrity_incident")).isPositive();
        assertThat(gateway.evaluationCalls).hasValue(0);
        assertThat(gateway.questionCalls).hasValue(0);
    }

    @Test
    void newStartedSessionCannotRecoverOrSubmitAfterItsRequiredCurrentBundleIsDeleted() {
        TestGateway gateway = new TestGateway(false);
        TestRig rig = rig("missing-current-bundle", "missing-current-bundle", gateway,
                TurnFailureInjector.NONE);
        InterviewSession started = rig.createAndStart();
        new JdbcTemplate(rig.dataSource).update("DELETE FROM question_bundle WHERE session_id=?",
                TestRig.SESSION_ID);

        assertThatThrownBy(() -> rig.recovery.recover(TestRig.SESSION_ID))
                .isInstanceOf(StateIntegrityException.class)
                .hasMessageContaining("plan-required current question");
        assertThatThrownBy(() -> rig.service.submitAnswer(
                submit(started, "answer-001", "idem-submit-missing-plan")))
                .isInstanceOf(StateIntegrityException.class)
                .hasMessageContaining("plan-required current question");
        assertThat(rig.store.countRows("state_integrity_incident")).isGreaterThanOrEqualTo(2);
        assertThat(rig.store.countRows("turn_work")).isZero();
        assertThat(gateway.evaluationCalls).hasValue(0);
    }

    @Test
    void duplicateSubmitReturnsOneCommittedResultWithoutRegeneratingQuestion() {
        TestGateway gateway = new TestGateway(false);
        TestRig rig = rig("duplicate", "first", gateway, TurnFailureInjector.NONE);
        InterviewSession started = rig.createAndStart();
        InterviewCommands.SubmitAnswer command = submit(started, "answer-001", "idem-submit-001");

        InterviewCommandResult first = rig.service.submitAnswer(command);
        InterviewCommandResult replay = rig.service.submitAnswer(command);

        assertThat(first.completed()).isTrue();
        assertThat(replay.idempotentReplay()).isTrue();
        assertThat(replay.session()).isEqualTo(first.session());
        assertThat(first.session().turns()).hasSize(1);
        assertThat(rig.store.countRows("turn_work")).isEqualTo(1);
        assertThat(gateway.evaluationCalls).hasValue(1);
        assertThat(gateway.questionCalls).hasValue(1);
        assertThat(rig.service.getAuditTrail(TestRig.SESSION_ID))
                .extracting(AuditEventContract::eventType)
                .contains(AuditEventType.IDEMPOTENT_REPLAY_RETURNED);
    }

    @Test
    void inFlightDuplicateReplaysWorkAndConcurrentOldVersionIsRejected() throws Exception {
        BlockingGateway gateway = new BlockingGateway();
        TestRig rig = rig("in-flight", "first", gateway, TurnFailureInjector.NONE);
        InterviewSession started = rig.createAndStart();
        InterviewCommands.SubmitAnswer command = submit(started, "answer-001", "idem-submit-001");

        CompletableFuture<InterviewCommandResult> processing = CompletableFuture.supplyAsync(
                () -> rig.service.submitAnswer(command));
        assertThat(gateway.evaluationEntered.await(5, TimeUnit.SECONDS)).isTrue();

        InterviewCommandResult duplicate = rig.service.submitAnswer(command);
        assertThat(duplicate.idempotentReplay()).isTrue();
        assertThat(duplicate.completed()).isFalse();
        assertThat(duplicate.workId()).isNotBlank();

        InterviewCommands.SubmitAnswer competing = new InterviewCommands.SubmitAnswer(
                started.sessionId(), started.sessionVersion(), started.currentQuestion().questionId(),
                "answer-competitor", "another answer", "idem-submit-competitor");
        assertThatThrownBy(() -> rig.service.submitAnswer(competing))
                .isInstanceOf(SessionVersionConflictException.class);

        gateway.allowEvaluation.countDown();
        InterviewCommandResult completed = processing.get(5, TimeUnit.SECONDS);
        assertThat(completed.completed()).isTrue();
        assertThat(completed.session().turns()).hasSize(1);
        assertThat(rig.store.countRows("turn_work")).isEqualTo(1);
        assertThat(gateway.delegate.evaluationCalls).hasValue(1);
        assertThat(gateway.delegate.questionCalls).hasValue(1);
    }

    @Test
    void twoServiceInstancesShareOneQuestionGenerationClaimAndOneFrozenBundle() throws Exception {
        BlockingQuestionGateway gateway = new BlockingQuestionGateway();
        OneShotFailureInjector crashAfterDecision = new OneShotFailureInjector(
                TurnFailurePoint.AFTER_DECISION_CHECKPOINT);
        TestRig rig = rig("multi-instance-question", "primary", gateway, crashAfterDecision);
        InterviewSession started = rig.createAndStart();
        assertThatThrownBy(() -> rig.service.submitAnswer(
                submit(started, "answer-001", "idem-submit")))
                .isInstanceOf(InjectedTurnCrashException.class);
        TurnWork decided = rig.store.findTurnWorkBySessionAndQuestion(
                TestRig.SESSION_ID, started.currentQuestion().questionId()).orElseThrow();
        assertThat(decided.status()).isEqualTo(TurnWorkStatus.DECIDED);

        PersistentInterviewApplicationService second = rig.newService(
                "secondary", gateway, TurnFailureInjector.NONE);
        CompletableFuture<InterviewCommandResult> first = CompletableFuture.supplyAsync(() ->
                rig.service.retryTurn(new InterviewCommands.RetryTurn(
                        TestRig.SESSION_ID, started.sessionVersion() + 1, decided.workId(), "retry-primary")));
        assertThat(gateway.questionEntered.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<InterviewCommandResult> loser = CompletableFuture.supplyAsync(() ->
                second.retryTurn(new InterviewCommands.RetryTurn(
                        TestRig.SESSION_ID, started.sessionVersion() + 1, decided.workId(), "retry-secondary")));

        gateway.allowQuestion.countDown();
        assertThat(first.get(5, TimeUnit.SECONDS).completed()).isTrue();
        assertThat(loser.get(5, TimeUnit.SECONDS).completed()).isTrue();
        assertThat(gateway.questionCalls).hasValue(1);
        assertThat(rig.store.countRows("question_bundle")).isEqualTo(2);
        TurnWork committed = rig.store.findTurnWork(decided.workId()).orElseThrow();
        assertThat(committed.status()).isEqualTo(TurnWorkStatus.COMMITTED);
        assertThat(committed.generatedBundleId()).isNotBlank();
        assertThat(committed.generatedAssessmentPlanId()).isNotBlank();
        assertThat(rig.store.findQuestionBundleByIssuerWork(TestRig.SESSION_ID, decided.workId()))
                .isPresent();
    }

    @Test
    void expiredGenerationLeaseIsTakenOverAndLateOwnerCannotCommitOrReleaseWinner() throws Exception {
        MutableClock clock = new MutableClock(CLOCK.instant());
        TakeoverGateway gateway = new TakeoverGateway();
        OneShotFailureInjector crashAfterDecision = new OneShotFailureInjector(
                TurnFailurePoint.AFTER_DECISION_CHECKPOINT);
        TestRig rig = rig("expired-generation-lease", "owner-a", gateway,
                crashAfterDecision, clock);
        InterviewSession started = rig.createAndStart();
        assertThatThrownBy(() -> rig.service.submitAnswer(
                submit(started, "answer-001", "idem-submit")))
                .isInstanceOf(InjectedTurnCrashException.class);
        TurnWork decided = rig.store.findTurnWorkBySessionAndQuestion(
                TestRig.SESSION_ID, started.currentQuestion().questionId()).orElseThrow();
        PersistentInterviewApplicationService ownerB = rig.newService(
                "owner-b", gateway, TurnFailureInjector.NONE);

        CompletableFuture<InterviewCommandResult> lateOwner = CompletableFuture.supplyAsync(() ->
                rig.service.retryTurn(new InterviewCommands.RetryTurn(
                        TestRig.SESSION_ID, started.sessionVersion() + 1,
                        decided.workId(), "retry-owner-a")));
        assertThat(gateway.firstCallEntered.await(5, TimeUnit.SECONDS)).isTrue();
        TurnWork firstClaim = rig.store.findTurnWork(decided.workId()).orElseThrow();
        assertThat(firstClaim.status()).isEqualTo(TurnWorkStatus.QUESTION_GENERATING);
        assertThat(firstClaim.generationEpoch()).isEqualTo(1);
        assertThat(rig.store.takeoverExpiredQuestionGeneration(decided.workId(), "too-early-owner",
                firstClaim.generationEpoch(), clock.instant().plusSeconds(45), clock.instant())).isFalse();

        clock.advance(Duration.ofSeconds(46));
        InterviewCommandResult winner = ownerB.retryTurn(new InterviewCommands.RetryTurn(
                TestRig.SESSION_ID, started.sessionVersion() + 1,
                decided.workId(), "retry-owner-b"));
        assertThat(winner.completed()).isTrue();
        TurnWork committedBeforeLateReturn = rig.store.findTurnWork(decided.workId()).orElseThrow();
        String winningBundleId = committedBeforeLateReturn.generatedBundleId();
        assertThat(committedBeforeLateReturn.status()).isEqualTo(TurnWorkStatus.COMMITTED);
        assertThat(committedBeforeLateReturn.generationEpoch()).isEqualTo(2);

        gateway.allowFirstCallReturn.countDown();
        assertThatThrownBy(() -> lateOwner.get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(StaleQuestionGenerationLeaseException.class);
        TurnWork finalWork = rig.store.findTurnWork(decided.workId()).orElseThrow();
        assertThat(finalWork.status()).isEqualTo(TurnWorkStatus.COMMITTED);
        assertThat(finalWork.generatedBundleId()).isEqualTo(winningBundleId);
        assertThat(finalWork.generationEpoch()).isEqualTo(2);
        assertThat(gateway.questionCalls).hasValue(2);
        assertThat(rig.store.countRows("question_bundle")).isEqualTo(2); // initial + one committed dynamic bundle
        assertThat(rig.store.findQuestionBundleByIssuerWork(TestRig.SESSION_ID, decided.workId()))
                .get().extracting(QuestionBundle::bundleId).isEqualTo(winningBundleId);
    }

    @Test
    void recoveryReleasesOnlyAnExpiredStrandedGenerationLease() {
        MutableClock clock = new MutableClock(CLOCK.instant());
        TestGateway gateway = new TestGateway(false);
        TestRig rig = rig("recover-expired-generation", "recovery", gateway,
                new OneShotFailureInjector(TurnFailurePoint.AFTER_DECISION_CHECKPOINT), clock);
        InterviewSession started = rig.createAndStart();
        assertThatThrownBy(() -> rig.service.submitAnswer(
                submit(started, "answer-001", "idem-submit")))
                .isInstanceOf(InjectedTurnCrashException.class);
        TurnWork decided = rig.store.findTurnWorkBySessionAndQuestion(
                TestRig.SESSION_ID, started.currentQuestion().questionId()).orElseThrow();
        Instant leaseUntil = clock.instant().plusSeconds(45);
        assertThat(rig.store.claimQuestionGeneration(decided.workId(), "dead-owner",
                decided.generationEpoch(), leaseUntil, clock.instant())).isTrue();

        RecoveredInterview liveLease = rig.recovery.recover(TestRig.SESSION_ID);
        assertThat(liveLease.activeWork().status()).isEqualTo(TurnWorkStatus.QUESTION_GENERATING);
        assertThat(liveLease.activeWork().generationOwner()).isEqualTo("dead-owner");

        clock.advance(Duration.ofSeconds(46));
        RecoveredInterview recovered = rig.recovery.recover(TestRig.SESSION_ID);
        assertThat(recovered.activeWork().status()).isEqualTo(TurnWorkStatus.DECIDED);
        assertThat(recovered.activeWork().generationOwner()).isNull();
        assertThat(recovered.activeWork().generationLeaseUntil()).isNull();
        assertThat(recovered.activeWork().generationEpoch()).isEqualTo(1);
    }

    @Test
    void liveGenerationLeaseReturnsBusyWithoutRecordingAProcessingFailure() throws Exception {
        MutableClock clock = new MutableClock(CLOCK.instant());
        BlockingQuestionGateway gateway = new BlockingQuestionGateway();
        TestRig rig = rig("live-generation-busy", "busy-a", gateway,
                new OneShotFailureInjector(TurnFailurePoint.AFTER_DECISION_CHECKPOINT), clock);
        InterviewSession started = rig.createAndStart();
        assertThatThrownBy(() -> rig.service.submitAnswer(
                submit(started, "answer-001", "idem-submit")))
                .isInstanceOf(InjectedTurnCrashException.class);
        TurnWork decided = rig.store.findTurnWorkBySessionAndQuestion(
                TestRig.SESSION_ID, started.currentQuestion().questionId()).orElseThrow();
        PersistentInterviewApplicationService waiter = rig.newService(
                "busy-b", gateway, TurnFailureInjector.NONE);

        CompletableFuture<InterviewCommandResult> owner = CompletableFuture.supplyAsync(() ->
                rig.service.retryTurn(new InterviewCommands.RetryTurn(
                        TestRig.SESSION_ID, started.sessionVersion() + 1,
                        decided.workId(), "retry-owner")));
        assertThat(gateway.questionEntered.await(5, TimeUnit.SECONDS)).isTrue();
        CompletableFuture<InterviewCommandResult> waiting = CompletableFuture.supplyAsync(() ->
                waiter.retryTurn(new InterviewCommands.RetryTurn(
                        TestRig.SESSION_ID, started.sessionVersion() + 1,
                        decided.workId(), "retry-waiter")));
        long waitUntil = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
        while (rig.store.findIdempotency(TestRig.SESSION_ID, InterviewCommandType.RETRY_TURN,
                        "retry-waiter").isEmpty()
                && System.nanoTime() < waitUntil) {
            Thread.sleep(10);
        }
        assertThat(rig.store.findTurnWork(decided.workId()).orElseThrow().developerRetryCount()).isEqualTo(1);
        clock.advance(Duration.ofSeconds(31));

        assertThatThrownBy(() -> waiting.get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(QuestionGenerationBusyException.class);
        TurnWork stillOwned = rig.store.findTurnWork(decided.workId()).orElseThrow();
        assertThat(stillOwned.status()).isEqualTo(TurnWorkStatus.QUESTION_GENERATING);
        assertThat(stillOwned.generationEpoch()).isEqualTo(1);
        assertThat(stillOwned.processingFailureCount()).isZero();
        assertThat(gateway.questionCalls).hasValue(1);

        clock.set(CLOCK.instant().plusSeconds(1));
        gateway.allowQuestion.countDown();
        assertThat(owner.get(5, TimeUnit.SECONDS).completed()).isTrue();
        assertThat(rig.store.findTurnWork(decided.workId()).orElseThrow().processingFailureCount()).isZero();
    }

    @Test
    void sameIdempotencyKeyRejectsDifferentInputAndStaleVersionStopsBeforeGateway() {
        TestGateway gateway = new TestGateway(false);
        TestRig rig = rig("conflicts", "first", gateway, TurnFailureInjector.NONE);
        InterviewSession started = rig.createAndStart();
        InterviewCommands.SubmitAnswer accepted = submit(started, "answer-001", "idem-submit-001");
        rig.service.submitAnswer(accepted);

        InterviewCommands.SubmitAnswer changed = new InterviewCommands.SubmitAnswer(
                accepted.sessionId(), accepted.expectedSessionVersion(), accepted.questionId(),
                accepted.answerId(), "different answer", accepted.idempotencyKey());
        assertThatThrownBy(() -> rig.service.submitAnswer(changed))
                .isInstanceOf(IdempotencyConflictException.class);

        TestGateway staleGateway = new TestGateway(false);
        TestRig staleRig = rig("stale", "second", staleGateway, TurnFailureInjector.NONE);
        InterviewSession staleStarted = staleRig.createAndStart();
        InterviewCommands.SubmitAnswer stale = new InterviewCommands.SubmitAnswer(
                staleStarted.sessionId(), staleStarted.sessionVersion() - 1,
                staleStarted.currentQuestion().questionId(), "answer-stale", "valid answer", "idem-stale");
        assertThatThrownBy(() -> staleRig.service.submitAnswer(stale))
                .isInstanceOf(SessionVersionConflictException.class);
        assertThat(staleGateway.evaluationCalls).hasValue(0);
        assertThat(staleGateway.questionCalls).hasValue(0);
        assertThat(staleRig.store.countRows("turn_work")).isZero();
    }

    @ParameterizedTest
    @EnumSource(TurnFailurePoint.class)
    void everyCrashPointLeavesARecoverableCheckpointAndNoHalfQuestion(TurnFailurePoint point) {
        TestGateway gateway = new TestGateway(false);
        OneShotFailureInjector injector = new OneShotFailureInjector(point);
        TestRig rig = rig("crash-" + point.name(), "first", gateway, injector);
        InterviewSession started = rig.createAndStart();

        assertThatThrownBy(() -> rig.service.submitAnswer(submit(started, "answer-001", "idem-submit-001")))
                .isInstanceOf(InjectedTurnCrashException.class);

        RecoveredInterview recovered = rig.recovery.recover(TestRig.SESSION_ID);
        assertThat(recovered.session().sessionVersion()).isEqualTo(3);
        assertThat(recovered.session().turnStatus()).isEqualTo(TurnStatus.ANSWER_ACCEPTED);
        assertThat(recovered.session().turns()).isEmpty();
        assertThat(recovered.session().currentQuestion().questionId())
                .isEqualTo(started.currentQuestion().questionId());
        assertThat(recovered.activeWork()).isNotNull();
        assertThat(recovered.activeWork().status()).isEqualTo(expectedCheckpoint(point));
        if (point == TurnFailurePoint.AFTER_EVALUATION_CHECKPOINT) {
            assertThat(recovered.activeWork().suggestion()).isNull();
            assertThat(recovered.activeWork().decision()).isNull();
        }

        InterviewCommandResult result = rig.service.retryTurn(new InterviewCommands.RetryTurn(
                TestRig.SESSION_ID, recovered.session().sessionVersion(), recovered.activeWork().workId(),
                "idem-retry-001"));
        assertThat(result.completed()).isTrue();
        assertThat(result.session().turns()).hasSize(1);
        assertThat(result.session().currentQuestion().questionId()).isEqualTo("question-002");
        assertThat(gateway.evaluationCalls).hasValue(1);
        assertThat(gateway.questionCalls).hasValue(1);
        rig.verifier.verify(rig.store.findSession(TestRig.SESSION_ID).orElseThrow());
    }

    @Test
    void closeAndReopenRestoresPendingWorkAndContinuesFromSavedCheckpoint() {
        String databaseUrl = databaseUrl("reopen-pending");
        TestGateway gateway = new TestGateway(false);
        TestRig first = rigAtUrl(databaseUrl, "before-close", gateway,
                new OneShotFailureInjector(TurnFailurePoint.AFTER_EVALUATION_CHECKPOINT));
        InterviewSession started = first.createAndStart();
        assertThatThrownBy(() -> first.service.submitAnswer(submit(started, "answer-001", "idem-submit-001")))
                .isInstanceOf(InjectedTurnCrashException.class);
        String workId = first.store.findSession(TestRig.SESSION_ID).orElseThrow().activeWorkId();
        first.shutdown();
        openRig = null;

        TestRig reopened = rigAtUrl(databaseUrl, "after-open", gateway, TurnFailureInjector.NONE);
        RecoveredInterview recovered = reopened.recovery.recover(TestRig.SESSION_ID);
        assertThat(recovered.session().turnStatus()).isEqualTo(TurnStatus.ANSWER_ACCEPTED);
        assertThat(recovered.activeWork().workId()).isEqualTo(workId);
        assertThat(recovered.activeWork().status()).isEqualTo(TurnWorkStatus.EVALUATED);
        assertThat(recovered.activeWork().suggestion()).isNull();
        assertThat(recovered.activeWork().decision()).isNull();

        InterviewCommandResult completed = reopened.service.retryTurn(new InterviewCommands.RetryTurn(
                TestRig.SESSION_ID, recovered.session().sessionVersion(), workId, "idem-retry-after-open"));
        assertThat(completed.session().turns()).hasSize(1);
        assertThat(completed.session().turns().getFirst().suggestion().source())
                .isEqualTo(LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
        assertThat(completed.session().turns().getFirst().decision().legacyActionSource())
                .isEqualTo(LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY);
        assertThat(gateway.evaluationCalls).hasValue(1);
        assertThat(gateway.questionCalls).hasValue(1);
    }

    @Test
    void committedStateWinsAfterReopenAndReplayDoesNotCallGateway() {
        String databaseUrl = databaseUrl("reopen-committed");
        TestGateway gateway = new TestGateway(false);
        TestRig first = rigAtUrl(databaseUrl, "before-close", gateway, TurnFailureInjector.NONE);
        InterviewSession started = first.createAndStart();
        InterviewCommands.SubmitAnswer command = submit(started, "answer-001", "idem-submit-001");
        InterviewCommandResult committed = first.service.submitAnswer(command);
        first.shutdown();
        openRig = null;

        TestGateway reopenedGateway = new TestGateway(false);
        TestRig reopened = rigAtUrl(databaseUrl, "after-open", reopenedGateway, TurnFailureInjector.NONE);
        RecoveredInterview recovered = reopened.recovery.recover(TestRig.SESSION_ID);
        InterviewCommandResult replay = reopened.service.submitAnswer(command);

        assertThat(recovered.activeWork()).isNull();
        assertThat(recovered.session()).isEqualTo(committed.session());
        assertThat(replay.idempotentReplay()).isTrue();
        assertThat(replay.session()).isEqualTo(committed.session());
        assertThat(reopenedGateway.evaluationCalls).hasValue(0);
        assertThat(reopenedGateway.questionCalls).hasValue(0);
    }

    @Test
    void skipDoesNotEvaluateAndRetryExhaustionMovesSessionToFailed() {
        TestGateway skipGateway = new TestGateway(false);
        TestRig skipRig = rig("skip", "first", skipGateway, TurnFailureInjector.NONE);
        InterviewSession started = skipRig.createAndStart();
        InterviewCommandResult skipped = skipRig.service.skipQuestion(new InterviewCommands.SkipQuestion(
                started.sessionId(), started.sessionVersion(), started.currentQuestion().questionId(),
                "answer-skip", "idem-skip"));
        assertThat(skipped.session().turns()).hasSize(1);
        assertThat(skipped.session().turns().getFirst().answer().submissionType())
                .isEqualTo(AnswerSubmissionType.SKIPPED);
        assertThat(skipGateway.evaluationCalls).hasValue(0);
        assertThat(skipGateway.questionCalls).hasValue(1);

        TestGateway failingGateway = new TestGateway(true);
        TestRig failingRig = rig("retry-exhaustion", "second", failingGateway, TurnFailureInjector.NONE);
        InterviewSession failingStarted = failingRig.createAndStart();
        assertThatThrownBy(() -> failingRig.service.submitAnswer(
                submit(failingStarted, "answer-fail", "idem-submit-fail")))
                .isInstanceOf(TurnProcessingException.class);
        StoredSession pending = failingRig.store.findSession(TestRig.SESSION_ID).orElseThrow();
        String workId = pending.activeWorkId();
        assertThatThrownBy(() -> failingRig.service.retryTurn(new InterviewCommands.RetryTurn(
                TestRig.SESSION_ID, pending.session().sessionVersion(), workId, "idem-retry-1")))
                .isInstanceOf(TurnProcessingException.class);
        assertThatThrownBy(() -> failingRig.service.retryTurn(new InterviewCommands.RetryTurn(
                TestRig.SESSION_ID, pending.session().sessionVersion(), workId, "idem-retry-2")))
                .isInstanceOf(TurnProcessingException.class);

        InterviewSession failed = failingRig.service.getCurrentState(TestRig.SESSION_ID);
        TurnWork failedWork = failingRig.store.findTurnWork(workId).orElseThrow();
        assertThat(failed.sessionStatus()).isEqualTo(SessionStatus.FAILED);
        assertThat(failed.endReason()).isEqualTo(InterviewEndReason.SYSTEM_FAILURE);
        assertThat(failedWork.status()).isEqualTo(TurnWorkStatus.FAILED);
        assertThat(failedWork.developerRetryCount()).isEqualTo(2);
        assertThat(failedWork.processingFailureCount()).isEqualTo(3);
        assertThat(failingGateway.evaluationCalls).hasValue(3);
    }

    @Test
    void oneAutomaticRetryIsPersistedAcrossStagesAndNotResetByDeveloperRetry() {
        SharedRetryGateway gateway = new SharedRetryGateway();
        TestRig rig = rig("shared-auto-retry", "first", gateway, TurnFailureInjector.NONE);
        InterviewSession started = rig.createAndStart();

        assertThatThrownBy(() -> rig.service.submitAnswer(
                submit(started, "answer-retry", "idem-submit-retry")))
                .isInstanceOf(TurnProcessingException.class)
                .extracting(exception -> ((TurnProcessingException) exception).errorCategory())
                .isEqualTo(ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE.name());

        StoredSession pending = rig.store.findSession(TestRig.SESSION_ID).orElseThrow();
        TurnWork work = rig.store.findTurnWork(pending.activeWorkId()).orElseThrow();
        assertThat(work.status()).isEqualTo(TurnWorkStatus.DECIDED);
        assertThat(work.automaticRetryCount()).isEqualTo(1);
        assertThat(gateway.evaluationCalls).hasValue(2);
        assertThat(gateway.questionCalls).hasValue(1);
        assertThat(pending.session().turnStatus()).isEqualTo(TurnStatus.ANSWER_ACCEPTED);
        assertThat(pending.session().turns()).isEmpty();

        InterviewCommandResult completed = rig.service.retryTurn(new InterviewCommands.RetryTurn(
                TestRig.SESSION_ID, pending.session().sessionVersion(), work.workId(), "idem-dev-retry"));
        assertThat(completed.completed()).isTrue();
        assertThat(completed.session().turns()).hasSize(1);
        assertThat(gateway.questionCalls).hasValue(2);
        assertThat(rig.store.findTurnWork(work.workId()).orElseThrow().automaticRetryCount()).isEqualTo(1);
        assertThat(rig.service.getAuditTrail(TestRig.SESSION_ID))
                .filteredOn(event -> event.eventType() == AuditEventType.OPERATION_RETRIED)
                .hasSize(2); // one automatic retry and one explicit developer retry
    }

    @Test
    void successfulPhysicalInvocationsArePersistedWithCheckpointsWithoutSensitivePayloads() {
        InvocationMetadataGateway gateway = new InvocationMetadataGateway();
        TestRig rig = rig("model-invocations", "metadata", gateway, TurnFailureInjector.NONE);
        InterviewSession started = rig.createAndStart();

        InterviewCommandResult result = rig.service.submitAnswer(
                submit(started, "answer-metadata", "idem-submit-metadata"));
        List<ModelInvocationRecord> invocations = rig.store.listModelInvocations(result.workId());

        assertThat(result.completed()).isTrue();
        assertThat(invocations).hasSize(2)
                .extracting(ModelInvocationRecord::producerRole)
                .containsExactly(ProducerRole.ANSWER_EVALUATOR, ProducerRole.QUESTION_GENERATOR);
        assertThat(invocations).allSatisfy(invocation -> {
            assertThat(invocation.metadata().requestedModel()).isEqualTo("qwen3.7-plus-2026-05-26");
            assertThat(invocation.metadata().httpStatus()).isEqualTo(200);
            assertThat(invocation.errorCategory()).isNull();
            assertThat(invocation.inputRefs()).isEmpty();
        });
    }

    @Test
    void auditTrailIsOrderedCompleteAndSnapshotTamperingIsRejected() {
        TestGateway gateway = new TestGateway(false);
        TestRig rig = rig("audit", "first", gateway, TurnFailureInjector.NONE);
        InterviewSession started = rig.createAndStart();
        rig.service.submitAnswer(submit(started, "answer-001", "idem-submit-001"));

        List<AuditEventContract> events = rig.service.getAuditTrail(TestRig.SESSION_ID);
        assertThat(events).isNotEmpty();
        for (int index = 0; index < events.size(); index++) {
            AuditEventContract event = events.get(index);
            assertThat(event.sequence()).isEqualTo(index + 1L);
            assertThat(event.eventId()).isNotBlank();
            assertThat(event.sessionId()).isEqualTo(TestRig.SESSION_ID);
            assertThat(event.occurredAt()).isNotNull();
            assertThat(event.correlationId()).isNotBlank();
            assertThat(event.operationId()).isNotBlank();
            assertThat(event.producerRole()).isNotNull();
            assertThat(event.componentVersion()).isNotBlank();
            assertThat(event.contractVersion()).isEqualTo("1.0");
            assertThat(event.inputRefs()).isNotNull();
            assertThat(event.outputRefs()).isNotNull();
            assertThat(event.status()).isNotNull();
            assertThat(event.reasonCode()).isNotNull();
            assertThat(event.shortBasis()).isNotBlank();
        }

        new JdbcTemplate(rig.dataSource).update(
                "UPDATE interview_snapshot SET snapshot_hash=? WHERE session_id=?",
                "0".repeat(64), TestRig.SESSION_ID);
        assertThatThrownBy(() -> rig.recovery.recover(TestRig.SESSION_ID))
                .isInstanceOf(StateIntegrityException.class)
                .hasMessageContaining("snapshot hash mismatch");
        assertThat(rig.store.countRows("state_integrity_incident")).isEqualTo(1);
    }

    private TurnWorkStatus expectedCheckpoint(TurnFailurePoint point) {
        return switch (point) {
            case AFTER_EVALUATION_CHECKPOINT -> TurnWorkStatus.EVALUATED;
            case AFTER_DECISION_CHECKPOINT -> TurnWorkStatus.DECIDED;
            case AFTER_QUESTION_CHECKPOINT, BEFORE_FINAL_COMMIT -> TurnWorkStatus.QUESTION_GENERATED;
        };
    }

    private InterviewCommands.SubmitAnswer submit(InterviewSession session, String answerId, String key) {
        return new InterviewCommands.SubmitAnswer(session.sessionId(), session.sessionVersion(),
                session.currentQuestion().questionId(), answerId, "valid answer", key);
    }

    private TestRig rig(String databaseName, String idNamespace, TurnProcessingGateway gateway,
                        TurnFailureInjector injector) {
        return rigAtUrl(databaseUrl(databaseName), idNamespace, gateway, injector);
    }

    private TestRig rig(String databaseName, String idNamespace, TurnProcessingGateway gateway,
                        TurnFailureInjector injector, Clock clock) {
        if (openRig != null) {
            openRig.shutdown();
        }
        openRig = new TestRig(databaseUrl(databaseName), idNamespace, gateway, injector, clock);
        return openRig;
    }

    private TestRig rigAtUrl(String databaseUrl, String idNamespace, TurnProcessingGateway gateway,
                             TurnFailureInjector injector) {
        if (openRig != null) {
            openRig.shutdown();
        }
        openRig = new TestRig(databaseUrl, idNamespace, gateway, injector);
        return openRig;
    }

    private String databaseUrl(String databaseName) {
        String path = tempDirectory.resolve(databaseName).toAbsolutePath().toString().replace('\\', '/');
        return "jdbc:h2:file:" + path + ";DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=10000";
    }

    private static InterviewPlanDefinition plan() {
        return new InterviewPlanDefinition("plan-001", 1, List.of(
                topic("topic-001", 1, TopicSourceType.INTERNSHIP, Difficulty.INTERMEDIATE),
                topic("topic-002", 2, TopicSourceType.PROJECT, Difficulty.INTERMEDIATE),
                topic("topic-003", 3, TopicSourceType.PROJECT, Difficulty.INTERMEDIATE),
                topic("topic-004", 4, TopicSourceType.EXPERIENCE_RELATED_FOUNDATION, Difficulty.BASIC),
                topic("topic-005", 5, TopicSourceType.INDEPENDENT_FOUNDATION, Difficulty.BASIC)
        ));
    }

    private static PlannedTopic topic(String id, int order, TopicSourceType source, Difficulty difficulty) {
        return new PlannedTopic(id, order, source, "Topic " + order, "Objective " + order,
                List.of("java.language"), difficulty);
    }

    private static InterviewQuestion firstQuestion() {
        return new InterviewQuestion("question-001", "Explain the first design?", QuestionKind.MAIN,
                QuestionTrigger.INTERVIEW_START, "topic-001", Difficulty.INTERMEDIATE,
                List.of("CAPABILITY:java.language"), List.of("EXPERIENCE:exp-001"));
    }

    private static final class TestRig {
        private static final String SESSION_ID = "session-001";
        private final DataSource dataSource;
        private final JdbcInterviewStore store;
        private final AuditTrailIntegrityVerifier verifier;
        private final InterviewRecoveryService recovery;
        private final PersistentInterviewApplicationService service;
        private final Clock clock;
        private boolean closed;

        private TestRig(String databaseUrl, String idNamespace, TurnProcessingGateway gateway,
                        TurnFailureInjector injector) {
            this(databaseUrl, idNamespace, gateway, injector, CLOCK);
        }

        private TestRig(String databaseUrl, String idNamespace, TurnProcessingGateway gateway,
                        TurnFailureInjector injector, Clock clock) {
            this.clock = clock;
            DriverManagerDataSource source = new DriverManagerDataSource(databaseUrl, "sa", "");
            this.dataSource = source;
            PersistenceJsonCodec codec = new PersistenceJsonCodec();
            InterviewInvariantChecker invariants = new InterviewInvariantChecker();
            this.store = new JdbcInterviewStore(source, codec);
            store.initializeSchema();
            this.verifier = new AuditTrailIntegrityVerifier(store, codec, invariants);
            this.recovery = new InterviewRecoveryService(store, verifier, clock);
            DecisionPolicy decisionPolicy = new DecisionPolicy();
            QuestionPolicy questionPolicy = new QuestionPolicy();
            InterviewEngine engine = new InterviewEngine(decisionPolicy, questionPolicy,
                    new TopicResultProjector(), invariants);
            this.service = new PersistentInterviewApplicationService(engine, decisionPolicy, questionPolicy,
                    invariants, store, codec, verifier, gateway, injector,
                    new SequentialIdentifiers(idNamespace), clock, new DataSourceTransactionManager(source));
        }

        private InterviewSession createAndStart() {
            InterviewCommandResult ready = service.createReady(new InterviewCommands.CreateReady(
                    SESSION_ID, "profile-001", plan(), "idem-create"));
            return service.start(new InterviewCommands.Start(SESSION_ID, ready.session().sessionVersion(),
                    "idem-start")).session();
        }

        private PersistentInterviewApplicationService newService(String namespace,
                                                                  TurnProcessingGateway gateway,
                                                                  TurnFailureInjector injector) {
            InterviewInvariantChecker invariants = new InterviewInvariantChecker();
            DecisionPolicy decisionPolicy = new DecisionPolicy();
            QuestionPolicy questionPolicy = new QuestionPolicy();
            InterviewEngine engine = new InterviewEngine(decisionPolicy, questionPolicy,
                    new TopicResultProjector(), invariants);
            return new PersistentInterviewApplicationService(engine, decisionPolicy, questionPolicy,
                    invariants, store, new PersistenceJsonCodec(), verifier, gateway, injector,
                    new SequentialIdentifiers(namespace), clock,
                    new DataSourceTransactionManager(dataSource));
        }

        private void shutdown() {
            if (!closed) {
                store.shutdown();
                closed = true;
            }
        }
    }

    private static final class SequentialIdentifiers implements IdentifierGenerator {
        private final String namespace;
        private final AtomicInteger sequence = new AtomicInteger();

        private SequentialIdentifiers(String namespace) {
            this.namespace = namespace;
        }

        @Override
        public String nextId(String prefix) {
            return prefix + "-" + namespace + "-" + sequence.incrementAndGet();
        }
    }

    private static final class OneShotFailureInjector implements TurnFailureInjector {
        private final TurnFailurePoint point;
        private final AtomicBoolean fired = new AtomicBoolean();

        private OneShotFailureInjector(TurnFailurePoint point) {
            this.point = point;
        }

        @Override
        public void check(TurnFailurePoint current) {
            if (current == point && fired.compareAndSet(false, true)) {
                throw new InjectedTurnCrashException(current);
            }
        }
    }

    private static final class TestGateway implements TurnProcessingGateway {
        private final boolean failEvaluation;
        private final AtomicInteger evaluationCalls = new AtomicInteger();
        private final AtomicInteger questionCalls = new AtomicInteger();

        private TestGateway(boolean failEvaluation) {
            this.failEvaluation = failEvaluation;
        }

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session,
                                         InterviewAnswer answer, QuestionAssessmentPlan assessmentPlan) {
            evaluationCalls.incrementAndGet();
            if (failEvaluation) {
                throw new IllegalStateException("scripted model failure");
            }
            AnswerEvaluation evaluation = new AnswerEvaluation(AnswerStatus.NORMAL, Relevance.RELEVANT,
                    Correctness.CORRECT, Completeness.COMPLETE, AnswerDepth.EXPECTED,
                    EvaluationConfidence.HIGH, CoverageAssessment.SUFFICIENT,
                    List.of(), List.of(), List.of(), List.of());
            return new EvaluationResult(evaluation);
        }

        private InterviewQuestion generateFixtureQuestion(InterviewSession session, FinalActionDecision decision) {
            int number = questionCalls.incrementAndGet() + 1;
            boolean switching = decision.finalAction() == DynamicAction.SWITCH_TOPIC;
            return new InterviewQuestion("question-" + String.format("%03d", number),
                    "Explain test scenario " + number + "?",
                    switching ? QuestionKind.MAIN : QuestionKind.DYNAMIC_FOLLOW_UP,
                    switching ? QuestionTrigger.SWITCH_TOPIC : QuestionTrigger.valueOf(decision.finalAction().name()),
                    switching ? decision.nextTopicId() : session.currentTopic().definition().topicId(),
                    decision.difficultyAfter(), List.of("CAPABILITY:java.language"),
                    List.of("CAPABILITY:java.language"));
        }

        private GeneratedQuestionResult generatedBundle(InterviewSession session, FinalActionDecision decision) {
            InterviewQuestion question = generateFixtureQuestion(session, decision);
            var criterion = new QuestionAssessmentPlanDraft.CriterionDraft(
                    "说明该问题要求的核心依据", "java.language", SafeFocusDimension.MECHANISM);
            return new GeneratedQuestionResult(new QuestionBundleDraft(question,
                    new QuestionAssessmentPlanDraft(List.of(criterion), List.of())));
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                                         InterviewSession session,
                                                         FinalActionDecision decision,
                                                         SafeFollowUpCue safeCue) {
            return generatedBundle(session, decision);
        }

        @Override
        public String fixtureId() {
            return "fixture-i2-scripted";
        }
    }

    private static final class BlockingGateway implements TurnProcessingGateway {
        private final TestGateway delegate = new TestGateway(false);
        private final CountDownLatch evaluationEntered = new CountDownLatch(1);
        private final CountDownLatch allowEvaluation = new CountDownLatch(1);

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session,
                                         InterviewAnswer answer, QuestionAssessmentPlan assessmentPlan) {
            evaluationEntered.countDown();
            try {
                if (!allowEvaluation.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("test did not release evaluation");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("test interrupted", exception);
            }
            return delegate.evaluate(context, session, answer, assessmentPlan);
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                                         InterviewSession session,
                                                         FinalActionDecision decision,
                                                         SafeFollowUpCue safeCue) {
            return delegate.generatedBundle(session, decision);
        }

        @Override
        public String fixtureId() {
            return delegate.fixtureId();
        }
    }

    private static final class BlockingQuestionGateway implements TurnProcessingGateway {
        private final TestGateway delegate = new TestGateway(false);
        private final AtomicInteger questionCalls = new AtomicInteger();
        private final CountDownLatch questionEntered = new CountDownLatch(1);
        private final CountDownLatch allowQuestion = new CountDownLatch(1);

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session,
                                         InterviewAnswer answer, QuestionAssessmentPlan assessmentPlan) {
            return delegate.evaluate(context, session, answer, assessmentPlan);
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                                         InterviewSession session,
                                                         FinalActionDecision decision,
                                                         SafeFollowUpCue safeCue) {
            questionCalls.incrementAndGet();
            questionEntered.countDown();
            try {
                if (!allowQuestion.await(5, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("test did not release question generation");
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("test interrupted", exception);
            }
            return delegate.generatedBundle(session, decision);
        }
    }

    private static final class TakeoverGateway implements TurnProcessingGateway {
        private final TestGateway delegate = new TestGateway(false);
        private final AtomicInteger questionCalls = new AtomicInteger();
        private final CountDownLatch firstCallEntered = new CountDownLatch(1);
        private final CountDownLatch allowFirstCallReturn = new CountDownLatch(1);

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session,
                                         InterviewAnswer answer, QuestionAssessmentPlan assessmentPlan) {
            return delegate.evaluate(context, session, answer, assessmentPlan);
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                                         InterviewSession session,
                                                         FinalActionDecision decision,
                                                         SafeFollowUpCue safeCue) {
            int call = questionCalls.incrementAndGet();
            if (call == 1) {
                firstCallEntered.countDown();
                try {
                    if (!allowFirstCallReturn.await(5, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("test did not release stale question owner");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("test interrupted", exception);
                }
            }
            return delegate.generatedBundle(session, decision);
        }
    }

    private static final class MutableClock extends Clock {
        private volatile Instant instant;

        private MutableClock(Instant initial) {
            this.instant = initial;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        private void set(Instant value) {
            instant = value;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            if (!ZoneOffset.UTC.equals(zone)) {
                throw new IllegalArgumentException("test clock only supports UTC");
            }
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    private static final class SharedRetryGateway implements TurnProcessingGateway {
        private final TestGateway delegate = new TestGateway(false);
        private final AtomicInteger evaluationCalls = new AtomicInteger();
        private final AtomicInteger questionCalls = new AtomicInteger();

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context,
                                         InterviewSession session,
                                         InterviewAnswer answer,
                                         QuestionAssessmentPlan assessmentPlan) {
            if (evaluationCalls.incrementAndGet() == 1) {
                throw new ModelGatewayException(ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE,
                        "scripted recoverable failure");
            }
            return delegate.evaluate(context, session, answer, assessmentPlan);
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                                         InterviewSession session,
                                                         FinalActionDecision decision,
                                                         SafeFollowUpCue safeCue) {
            if (questionCalls.incrementAndGet() == 1) {
                throw new ModelGatewayException(ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE,
                        "scripted recoverable failure after automatic budget was consumed");
            }
            return delegate.generatedBundle(session, decision);
        }
    }

    private static final class InvocationMetadataGateway implements TurnProcessingGateway {
        private final TestGateway delegate = new TestGateway(false);

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context,
                                         InterviewSession session,
                                         InterviewAnswer answer,
                                         QuestionAssessmentPlan assessmentPlan) {
            EvaluationResult result = delegate.evaluate(context, session, answer, assessmentPlan);
            return new EvaluationResult(result.evaluation(), null,
                    invocation(context, ProducerRole.ANSWER_EVALUATOR));
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context,
                                                         InterviewSession session,
                                                         FinalActionDecision decision,
                                                         SafeFollowUpCue safeCue) {
            GeneratedQuestionResult drafted = delegate.generatedBundle(session, decision);
            return new GeneratedQuestionResult(drafted.bundleDraft(), null,
                    invocation(context, ProducerRole.QUESTION_GENERATOR));
        }

        private ModelInvocationRecord invocation(TurnProcessingContext context, ProducerRole role) {
            ModelInvocationMetadata metadata = new ModelInvocationMetadata(
                    "FAKE", "cn-beijing", "fake-host-v1", "qwen3.7-plus-2026-05-26",
                    "qwen3.7-plus-2026-05-26", "model-config-v1", "prompt-v1", "1.0",
                    "response-" + role.name(), "stop", new ModelTokenUsage(10, 10, 20),
                    CLOCK.instant(), CLOCK.instant(), context.attemptIndex(), 200, null);
            return new ModelInvocationRecord("invocation-" + role.name(), context.sessionId(), context.workId(),
                    role, metadata, null, List.of());
        }
    }
}


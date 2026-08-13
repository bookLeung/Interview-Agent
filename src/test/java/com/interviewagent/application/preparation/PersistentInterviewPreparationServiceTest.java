package com.interviewagent.application.preparation;

import com.interviewagent.adapter.input.LanguageHintDetector;
import com.interviewagent.adapter.input.ResumeSanitizer;
import com.interviewagent.application.*;
import com.interviewagent.application.journey.InterviewJourney;
import com.interviewagent.application.journey.InterviewJourneyCommands;
import com.interviewagent.application.journey.InterviewJourneyPhase;
import com.interviewagent.application.journey.InterviewJourneyService;
import com.interviewagent.evaluation.multiturn.MultiTurnOfflineEvaluationRunner;
import com.interviewagent.evaluation.multiturn.MultiTurnOfflineReport;
import com.interviewagent.evaluation.multiturn.MultiTurnOfflineReportWriter;
import com.interviewagent.evaluation.multiturn.MultiTurnOfflineSession;
import com.interviewagent.evaluation.multiturn.MultiTurnScript;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.audit.AuditEventType;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogLoader;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import com.interviewagent.model.gateway.*;
import com.interviewagent.persistence.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Path;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PersistentInterviewPreparationServiceTest {
    private static final String SESSION_ID = "session-preparation-001";
    private static final Instant NOW = Instant.parse("2026-07-20T08:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String RESUME = """
            姓名：Synthetic Candidate
            电话：139-0000-1234
            邮箱：raw.person@example.test
            地址：北京市原文地址一号
            使用 Java 和 Spring Boot 开发课程预约项目，负责 MySQL 事务和重复提交处理。
            """.strip();
    private static final String JD = "联系人邮箱：jd.owner@example.test\n岗位地址：上海市原文地址二号\nJava 后端开发";

    @TempDir
    Path tempDirectory;

    private final List<TestRig> rigs = new ArrayList<>();

    @AfterEach
    void closeDatabases() {
        rigs.forEach(TestRig::shutdown);
    }

    @Test
    void successfulPreparationPublishesReadyOnlyWithBothProfileAndPlanCommitted() throws Exception {
        ScriptedPreparationGateway gateway = new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.SUCCESS));
        TestRig rig = rig("success", gateway);

        PreparationCommandResult result = rig.service.create(createCommand());

        assertThat(result.completed()).isTrue();
        assertThat(result.session().sessionStatus()).isEqualTo(SessionStatus.READY);
        assertThat(result.session().sessionVersion()).isEqualTo(2);
        assertThat(result.session().profileId()).isNotBlank();
        assertThat(result.session().plan()).isNotNull();
        StoredSession stored = rig.store.findSession(SESSION_ID).orElseThrow();
        PreparationContext context = rig.store.findPreparationContext(SESSION_ID).orElseThrow();
        PreparationWork work = rig.store.findPreparationWork(result.workId()).orElseThrow();
        assertThat(stored.session()).isEqualTo(result.session());
        assertThat(stored.activeWorkId()).isNull();
        assertThat(context.resumeProfile()).isNotNull();
        assertThat(context.interviewPlan()).isNotNull();
        assertThat(context.resumeContract()).isNotNull();
        assertThat(context.planContract()).isNotNull();
        assertThat(context.resumeContract().contractVersion()).isEqualTo("1.0");
        assertThat(context.planContract().contractVersion()).isEqualTo("1.0");
        assertThat(context.resumeContract().result()).isEqualTo(context.resumeProfile());
        assertThat(context.planContract().result()).isEqualTo(context.interviewPlan());
        assertThat(work.status()).isEqualTo(PreparationWorkStatus.COMMITTED);
        assertThat(rig.store.countRows("preparation_context")).isEqualTo(1);
        assertThat(rig.store.countRows("preparation_work")).isEqualTo(1);
        assertThat(rig.store.countRows("model_invocation")).isEqualTo(2);
        assertThat(rig.store.listAuditEvents(SESSION_ID))
                .extracting(event -> event.eventType())
                .containsSubsequence(AuditEventType.RESUME_SANITIZED,
                        AuditEventType.RESUME_PARSE_STARTED,
                        AuditEventType.RESUME_PARSE_SUCCEEDED,
                        AuditEventType.PLAN_GENERATION_STARTED,
                        AuditEventType.PLAN_GENERATION_SUCCEEDED,
                        AuditEventType.INTERVIEW_READY);
        rig.verifier.verify(stored);
    }

    @Test
    void i6JourneyRunsOfflineFromResumeToDeterministicTerminalProjection() throws Exception {
        TestRig rig = rig("i6-journey", new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.SUCCESS)));

        InterviewJourney prepared = rig.journey.create(new InterviewJourneyCommands.Create(
                SESSION_ID, RESUME, JD, "i6-create"));
        assertThat(prepared.phase()).isEqualTo(InterviewJourneyPhase.READY_TO_START);
        assertThat(prepared.candidateProfile()).isNotNull();
        assertThat(prepared.terminalResult()).isNull();

        InterviewJourney active = rig.journey.start(new InterviewJourneyCommands.Start(
                SESSION_ID, prepared.session().sessionVersion(), "i6-start"));
        for (int index = 1; index <= 5; index++) {
            assertThat(active.phase()).isEqualTo(InterviewJourneyPhase.AWAITING_ANSWER);
            active = rig.journey.submitAnswer(new InterviewJourneyCommands.SubmitAnswer(
                    SESSION_ID, active.session().sessionVersion(), active.session().currentQuestion().questionId(),
                    "i6-answer-" + index, "Java transaction handling", "i6-answer-key-" + index));
        }

        assertThat(active.phase()).isEqualTo(InterviewJourneyPhase.COMPLETED);
        assertThat(active.terminalResult().endReason()).isEqualTo(InterviewEndReason.PLAN_COMPLETED);
        assertThat(active.terminalResult().totalQuestionCount()).isEqualTo(5);
        assertThat(active.terminalResult().topicOutcomes()).hasSize(5);
        assertThat(active.terminalResult().review().endSummary()).isEqualTo("已完成全部面试主题。");
        assertThat(active.terminalResult().review().plannedTopicCount()).isEqualTo(5);
        assertThat(active.terminalResult().review().coveredTopicCount()).isEqualTo(5);
        assertThat(active.terminalResult().review().mainQuestionCount()).isEqualTo(5);
        assertThat(active.terminalResult().review().followUpQuestionCount()).isZero();
        assertThat(active.terminalResult().review().topics())
                .allSatisfy(topic -> {
                    assertThat(topic.status()).isEqualTo(com.interviewagent.application.journey.ReviewTopicStatus.COMPLETED);
                    assertThat(topic.result()).isNotNull();
                    assertThat(topic.questions()).hasSize(1);
                    assertThat(topic.questions().getFirst().resolved()).isTrue();
                    assertThat(topic.questions().getFirst().answerText()).isEqualTo("Java transaction handling");
                });
        assertThat(rig.journey.current(SESSION_ID)).isEqualTo(active);
        assertThat(rig.store.countRows("question_bundle")).isEqualTo(5);
    }

    @Test
    void multiTurnExecutableScriptsRunThroughI6WithAuditableOfflineReport() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        List<MultiTurnScript> scripts = List.of(
                readMultiTurnScript(mapper, "MT-001-deepen-and-switch.v1.json"),
                readMultiTurnScript(mapper, "MT-002-simplify-and-switch.v1.json"),
                readMultiTurnScript(mapper, "MT-003-clarify-follow-up-switch.v1.json"));
        java.util.Map<String, TestRig> scriptRigs = new java.util.LinkedHashMap<>();
        for (MultiTurnScript script : scripts) {
            scriptRigs.put(script.scriptId(), rig(script.scriptId(), new ScriptedPreparationGateway(
                    List.of(Outcome.SUCCESS), List.of(Outcome.SUCCESS), true), new MultiTurnJourneyGateway()));
        }

        MultiTurnOfflineReport report = new MultiTurnOfflineEvaluationRunner().run("offline-i6-multi-turn-test",
                scripts, script -> new JourneyOfflineSession(scriptRigs.get(script.scriptId()).journey,
                        scriptRigs.get(script.scriptId()).store));

        assertThat(report.engineeringFailures()).isEmpty();
        assertThat(report.modelEffectFindings()).isEmpty();
        assertThat(report.scripts()).hasSize(3).allSatisfy(script -> {
            assertThat(script.passed()).isTrue();
            assertThat(script.terminal().terminalProjectionPresent()).isTrue();
            assertThat(script.terminal().phase()).isEqualTo("TERMINATED");
            assertThat(script.steps()).allSatisfy(step -> {
                assertThat(step.stateProgressed()).isTrue();
                assertThat(step.questionBundleFrozen()).isTrue();
                assertThat(step.recoveryConsistent()).isTrue();
                assertThat(step.expectationMatched()).isTrue();
            });
        });
        Path reportPath = new MultiTurnOfflineReportWriter(mapper).write(tempDirectory.resolve("multi-turn-report"), report);
        assertThat(Files.readString(reportPath)).contains("SCRIPTED_OFFLINE", "engineeringFailures", "modelEffectFindings")
                .doesNotContain(RESUME).doesNotContain("Java transaction handling");
    }

    private MultiTurnScript readMultiTurnScript(ObjectMapper mapper, String filename) throws Exception {
        return mapper.readValue(Path.of("eval", "multi-turn", filename).toFile(), MultiTurnScript.class);
    }

    @Test
    void i6TerminalReviewMarksAUserInterruptedTopicWithoutInventingAResult() throws Exception {
        TestRig rig = rig("i6-terminal-terminated", new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.SUCCESS)));
        InterviewJourney prepared = rig.journey.create(new InterviewJourneyCommands.Create(
                SESSION_ID, RESUME, JD, "i6-terminate-create"));
        InterviewJourney active = rig.journey.start(new InterviewJourneyCommands.Start(
                SESSION_ID, prepared.session().sessionVersion(), "i6-terminate-start"));

        InterviewJourney terminal = rig.journey.terminate(new InterviewJourneyCommands.Terminate(
                SESSION_ID, active.session().sessionVersion(), "i6-terminate"));

        assertThat(terminal.phase()).isEqualTo(InterviewJourneyPhase.TERMINATED);
        assertThat(terminal.terminalResult().review().endSummary()).isEqualTo("本场面试由候选人主动结束。");
        assertThat(terminal.terminalResult().review().mainQuestionCount()).isEqualTo(1);
        assertThat(terminal.terminalResult().review().followUpQuestionCount()).isZero();
        assertThat(terminal.terminalResult().review().topics()).singleElement().satisfies(topic -> {
            assertThat(topic.status()).isEqualTo(com.interviewagent.application.journey.ReviewTopicStatus.INTERRUPTED);
            assertThat(topic.result()).isNull();
            assertThat(topic.reviewCapabilityIds()).isEmpty();
            assertThat(topic.questions()).singleElement().satisfies(question -> {
                assertThat(question.resolved()).isFalse();
                assertThat(question.answerSubmissionType()).isNull();
                assertThat(question.answerText()).isNull();
            });
        });
    }

    @Test
    void i6JourneyExposesPreparationFailureAsRetryableDurableCheckpoint() throws Exception {
        TestRig rig = rig("i6-preparation-failure", new ScriptedPreparationGateway(
                List.of(Outcome.PERMANENT_FAILURE, Outcome.SUCCESS), List.of(Outcome.SUCCESS)));

        assertThatThrownBy(() -> rig.journey.create(new InterviewJourneyCommands.Create(
                SESSION_ID, RESUME, JD, "i6-failing-create")))
                .isInstanceOf(PreparationProcessingException.class);

        InterviewJourney failed = rig.journey.current(SESSION_ID);
        assertThat(failed.phase()).isEqualTo(InterviewJourneyPhase.PREPARING);
        assertThat(failed.failure()).isNotNull();
        assertThat(failed.failure().stage()).isEqualTo("PREPARATION");
        assertThat(failed.failure().category()).isEqualTo(ModelErrorCategory.MODEL_REQUEST_INVALID.name());
        assertThat(failed.failure().retryable()).isTrue();

        InterviewJourney recovered = rig.journey.retryPreparation(new InterviewJourneyCommands.RetryPreparation(
                SESSION_ID, failed.session().sessionVersion(), failed.activeWorkId(), "i6-preparation-retry"));
        assertThat(recovered.phase()).isEqualTo(InterviewJourneyPhase.READY_TO_START);
        assertThat(recovered.failure()).isNull();
    }

    @Test
    void failedPlanKeepsParsedCheckpointAndExplicitRetryDoesNotParseAgain() throws Exception {
        ScriptedPreparationGateway gateway = new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.PERMANENT_FAILURE, Outcome.SUCCESS));
        TestRig rig = rig("plan-retry", gateway);

        assertThatThrownBy(() -> rig.service.create(createCommand()))
                .isInstanceOf(PreparationProcessingException.class)
                .hasMessageContaining("preparation model processing failed");

        StoredSession failed = rig.store.findSession(SESSION_ID).orElseThrow();
        PreparationWork checkpoint = rig.store.findPreparationWork(failed.activeWorkId()).orElseThrow();
        PreparationContext context = rig.store.findPreparationContext(SESSION_ID).orElseThrow();
        assertThat(failed.session().sessionStatus()).isEqualTo(SessionStatus.PREPARING);
        assertThat(failed.session().sessionVersion()).isEqualTo(1);
        assertThat(checkpoint.status()).isEqualTo(PreparationWorkStatus.RESUME_PARSED);
        assertThat(context.resumeProfile()).isNotNull();
        assertThat(context.interviewPlan()).isNull();
        assertThat(gateway.parseCalls).hasValue(1);
        assertThat(gateway.planCalls).hasValue(1);

        PreparationCommandResult retried = rig.service.retry(new PreparationCommands.RetryPreparation(
                SESSION_ID, failed.session().sessionVersion(), checkpoint.workId(), "idem-preparation-retry-1"));

        assertThat(retried.completed()).isTrue();
        assertThat(retried.session().sessionStatus()).isEqualTo(SessionStatus.READY);
        assertThat(gateway.parseCalls).hasValue(1);
        assertThat(gateway.planCalls).hasValue(2);
        assertThat(rig.store.findPreparationWork(checkpoint.workId()).orElseThrow().developerRetryCount())
                .isEqualTo(1);
    }

    @Test
    void automaticRetryAllowanceIsSharedByParseAndPlanAndDeveloperRetryDoesNotResetIt() throws Exception {
        ScriptedPreparationGateway gateway = new ScriptedPreparationGateway(
                List.of(Outcome.RETRYABLE_FAILURE, Outcome.SUCCESS),
                List.of(Outcome.RETRYABLE_FAILURE, Outcome.RETRYABLE_FAILURE,
                        Outcome.RETRYABLE_FAILURE, Outcome.SUCCESS));
        TestRig rig = rig("shared-retry", gateway);

        assertThatThrownBy(() -> rig.service.create(createCommand()))
                .isInstanceOf(PreparationProcessingException.class);
        StoredSession stored = rig.store.findSession(SESSION_ID).orElseThrow();
        PreparationWork afterCreate = rig.store.findPreparationWork(stored.activeWorkId()).orElseThrow();
        assertThat(afterCreate.status()).isEqualTo(PreparationWorkStatus.RESUME_PARSED);
        assertThat(afterCreate.automaticRetryCount()).isEqualTo(1);
        assertThat(gateway.parseCalls).hasValue(2);
        assertThat(gateway.planCalls).hasValue(1);

        assertThatThrownBy(() -> rig.service.retry(new PreparationCommands.RetryPreparation(
                SESSION_ID, 1, afterCreate.workId(), "idem-preparation-retry-1")))
                .isInstanceOf(PreparationProcessingException.class);
        PreparationWork afterFirstDeveloperRetry = rig.store.findPreparationWork(afterCreate.workId()).orElseThrow();
        assertThat(afterFirstDeveloperRetry.automaticRetryCount()).isEqualTo(1);
        assertThat(afterFirstDeveloperRetry.developerRetryCount()).isEqualTo(1);
        assertThat(gateway.planCalls).hasValue(2);

        assertThatThrownBy(() -> rig.service.retry(new PreparationCommands.RetryPreparation(
                SESSION_ID, 1, afterCreate.workId(), "idem-preparation-retry-2")))
                .isInstanceOf(PreparationProcessingException.class);
        PreparationCommandResult completed = rig.service.retry(new PreparationCommands.RetryPreparation(
                SESSION_ID, 1, afterCreate.workId(), "idem-preparation-retry-3"));
        PreparationWork finalWork = rig.store.findPreparationWork(afterCreate.workId()).orElseThrow();
        assertThat(completed.completed()).isTrue();
        assertThat(finalWork.automaticRetryCount()).isEqualTo(1);
        assertThat(finalWork.developerRetryCount()).isEqualTo(3);
        assertThat(gateway.parseCalls).hasValue(2);
        assertThat(gateway.planCalls).hasValue(4);
    }

    @Test
    void recoveryRecognizesResumeParsedBreakpointAfterDatabaseReopen() throws Exception {
        String databaseUrl = databaseUrl("recovery");
        ScriptedPreparationGateway gateway = new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.PERMANENT_FAILURE));
        TestRig first = rigAtUrl(databaseUrl, "before-reopen", gateway);
        assertThatThrownBy(() -> first.service.create(createCommand()))
                .isInstanceOf(PreparationProcessingException.class);
        String workId = first.store.findSession(SESSION_ID).orElseThrow().activeWorkId();
        first.shutdown();

        ScriptedPreparationGateway reopenedGateway = new ScriptedPreparationGateway(
                List.of(), List.of(Outcome.SUCCESS));
        TestRig reopened = rigAtUrl(databaseUrl, "after-reopen", reopenedGateway);
        RecoveredInterview recovered = reopened.recovery.recover(SESSION_ID);

        assertThat(recovered.session().sessionStatus()).isEqualTo(SessionStatus.PREPARING);
        assertThat(recovered.activeWork()).isNull();
        assertThat(recovered.activePreparationWork()).isNotNull();
        assertThat(recovered.activePreparationWork().workId()).isEqualTo(workId);
        assertThat(recovered.activePreparationWork().status()).isEqualTo(PreparationWorkStatus.RESUME_PARSED);
        PreparationContext context = reopened.store.findPreparationContext(SESSION_ID).orElseThrow();
        assertThat(context.resumeProfile()).isNotNull();
        assertThat(context.interviewPlan()).isNull();

        PreparationCommandResult resumed = reopened.service.retry(new PreparationCommands.RetryPreparation(
                SESSION_ID, recovered.session().sessionVersion(), workId,
                "idem-preparation-retry-after-reopen"));
        assertThat(resumed.completed()).isTrue();
        assertThat(resumed.session().sessionStatus()).isEqualTo(SessionStatus.READY);
        assertThat(reopenedGateway.parseCalls).hasValue(0);
        assertThat(reopenedGateway.planCalls).hasValue(1);
    }

    @Test
    void retryRejectsCapabilityCatalogVersionDriftAfterRestart() throws Exception {
        String databaseUrl = databaseUrl("catalog-drift");
        TestRig first = rigAtUrl(databaseUrl, "catalog-v1", new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.PERMANENT_FAILURE)));
        assertThatThrownBy(() -> first.service.create(createCommand()))
                .isInstanceOf(PreparationProcessingException.class);
        StoredSession stored = first.store.findSession(SESSION_ID).orElseThrow();
        String workId = stored.activeWorkId();
        first.shutdown();

        CapabilityCatalog v1 = new CapabilityCatalogLoader()
                .loadClasspath("/capabilities/java-backend-campus-v1.yaml");
        CapabilityCatalog v2 = new CapabilityCatalog("2.0", v1.scope(), v1.nodes());
        ScriptedPreparationGateway gateway = new ScriptedPreparationGateway(List.of(), List.of(Outcome.SUCCESS));
        TestRig reopened = new TestRig(databaseUrl, "catalog-v2", gateway, v2);
        rigs.add(reopened);

        assertThatThrownBy(() -> reopened.service.retry(new PreparationCommands.RetryPreparation(
                SESSION_ID, 1, workId, "idem-catalog-drift")))
                .isInstanceOf(StateIntegrityException.class)
                .hasMessageContaining("catalog version mismatch");
        assertThat(gateway.parseCalls).hasValue(0);
        assertThat(gateway.planCalls).hasValue(0);
        assertThat(reopened.store.countRows("state_integrity_incident")).isEqualTo(1);
    }

    @Test
    void successfulPhysicalPlanAttemptIsKeptAsOrphanWhenOverallDeadlineExpiresBeforeCommit() throws Exception {
        MutableClock clock = new MutableClock(NOW);
        ScriptedPreparationGateway delegate = new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.SUCCESS));
        PreparationProcessingGateway expiring = new PreparationProcessingGateway() {
            @Override
            public PreparationProcessingResult.ResumeParsed parseResume(PreparationProcessingContext context,
                    ResumeContract.Input input, CapabilityCatalog capabilityCatalog) {
                return delegate.parseResume(context, input, capabilityCatalog);
            }

            @Override
            public PreparationProcessingResult.PlanGenerated generatePlan(PreparationProcessingContext context,
                    PlanContract.Input input, ResumeContract.Profile profile,
                    CapabilityCatalog capabilityCatalog) {
                PreparationProcessingResult.PlanGenerated result = delegate.generatePlan(
                        context, input, profile, capabilityCatalog);
                clock.advance(Duration.ofSeconds(61));
                return result;
            }
        };
        CapabilityCatalog catalog = new CapabilityCatalogLoader()
                .loadClasspath("/capabilities/java-backend-campus-v1.yaml");
        TestRig rig = new TestRig(databaseUrl("deadline-orphan"), "deadline", expiring, catalog, clock);
        rigs.add(rig);

        assertThatThrownBy(() -> rig.service.create(createCommand()))
                .isInstanceOf(PreparationProcessingException.class)
                .extracting(error -> ((PreparationProcessingException) error).errorCategory())
                .isEqualTo(ModelErrorCategory.MODEL_TIMEOUT.name());
        StoredSession stored = rig.store.findSession(SESSION_ID).orElseThrow();
        PreparationContext context = rig.store.findPreparationContext(SESSION_ID).orElseThrow();
        assertThat(stored.session().sessionStatus()).isEqualTo(SessionStatus.PREPARING);
        assertThat(context.interviewPlan()).isNull();
        assertThat(context.planContract()).isNull();
        assertThat(rig.store.countRows("model_invocation")).isEqualTo(2);
    }

    @Test
    void rawPiiNeverAppearsInDatabaseOrAuditAndDefaultPathUsesOnlyScriptedGateway() throws Exception {
        assertThat(System.getProperty("interview.real-model.enabled")).isEqualTo("false");
        ScriptedPreparationGateway gateway = new ScriptedPreparationGateway(
                List.of(Outcome.SUCCESS), List.of(Outcome.SUCCESS));
        TestRig rig = rig("pii", gateway);

        PreparationCommandResult result = rig.service.create(createCommand());
        PreparationContext context = rig.store.findPreparationContext(SESSION_ID).orElseThrow();
        assertThat(context.sanitizedResumeText())
                .contains(ResumeSanitizer.NAME_MARKER, ResumeSanitizer.PHONE_MARKER,
                        ResumeSanitizer.EMAIL_MARKER, ResumeSanitizer.ADDRESS_MARKER)
                .doesNotContain("Synthetic Candidate", "139-0000-1234",
                        "raw.person@example.test", "北京市原文地址一号");
        assertThat(context.sanitizedJdText())
                .contains(ResumeSanitizer.EMAIL_MARKER)
                .doesNotContain("jd.owner@example.test");

        String persistedText = rig.allPersistedText();
        assertThat(persistedText).doesNotContain(
                "Synthetic Candidate", "139-0000-1234", "raw.person@example.test",
                "北京市原文地址一号", "jd.owner@example.test", "上海市原文地址二号");
        assertThat(rig.store.listAuditEvents(SESSION_ID))
                .allSatisfy(event -> assertThat(event.toString()).doesNotContain(
                        "Synthetic Candidate", "raw.person@example.test", "jd.owner@example.test"));
        assertThat(result.completed()).isTrue();
        assertThat(gateway.fixtureId()).isEqualTo("fixture-i4-scripted-offline");
    }

    private PreparationCommands.CreateInterview createCommand() {
        return new PreparationCommands.CreateInterview(SESSION_ID, RESUME, JD, "idem-preparation-create");
    }

    private TestRig rig(String databaseName, ScriptedPreparationGateway gateway) throws Exception {
        return rigAtUrl(databaseUrl(databaseName), databaseName, gateway);
    }

    private TestRig rig(String databaseName, ScriptedPreparationGateway gateway,
                        TurnProcessingGateway turnGateway) throws Exception {
        TestRig rig = new TestRig(databaseUrl(databaseName), databaseName, gateway,
                new CapabilityCatalogLoader().loadClasspath("/capabilities/java-backend-campus-v1.yaml"), CLOCK,
                turnGateway);
        rigs.add(rig);
        return rig;
    }

    private TestRig rigAtUrl(String databaseUrl, String namespace,
                             ScriptedPreparationGateway gateway) throws Exception {
        TestRig rig = new TestRig(databaseUrl, namespace, gateway);
        rigs.add(rig);
        return rig;
    }

    private String databaseUrl(String databaseName) {
        String path = tempDirectory.resolve(databaseName).toAbsolutePath().toString().replace('\\', '/');
        return "jdbc:h2:file:" + path + ";DB_CLOSE_ON_EXIT=FALSE;LOCK_TIMEOUT=10000";
    }

    private enum Outcome {
        SUCCESS,
        RETRYABLE_FAILURE,
        PERMANENT_FAILURE
    }

    private static final class ScriptedPreparationGateway implements PreparationProcessingGateway {
        private final Deque<Outcome> parseOutcomes;
        private final Deque<Outcome> planOutcomes;
        private final boolean multiTurnDifficulties;
        private final AtomicInteger parseCalls = new AtomicInteger();
        private final AtomicInteger planCalls = new AtomicInteger();

        private ScriptedPreparationGateway(List<Outcome> parseOutcomes, List<Outcome> planOutcomes) {
            this(parseOutcomes, planOutcomes, false);
        }

        private ScriptedPreparationGateway(List<Outcome> parseOutcomes, List<Outcome> planOutcomes,
                                           boolean multiTurnDifficulties) {
            this.parseOutcomes = new ArrayDeque<>(parseOutcomes);
            this.planOutcomes = new ArrayDeque<>(planOutcomes);
            this.multiTurnDifficulties = multiTurnDifficulties;
        }

        @Override
        public PreparationProcessingResult.ResumeParsed parseResume(
                PreparationProcessingContext context,
                ResumeContract.Input input,
                CapabilityCatalog capabilityCatalog) {
            parseCalls.incrementAndGet();
            apply(parseOutcomes);
            ResumeContract.Profile profile = profile(context, input);
            ContractEnvelope<ResumeContract.Profile> contract = new ContractEnvelope<>(
                    "1.0", context.operationId(), context.inputRefs(), ProducerRole.RESUME_PARSER,
                    profile, List.of());
            return new PreparationProcessingResult.ResumeParsed(contract,
                    invocation(context, ProducerRole.RESUME_PARSER));
        }

        @Override
        public PreparationProcessingResult.PlanGenerated generatePlan(
                PreparationProcessingContext context,
                PlanContract.Input input,
                ResumeContract.Profile validatedProfile,
                CapabilityCatalog capabilityCatalog) {
            planCalls.incrementAndGet();
            apply(planOutcomes);
            PlanContract.InterviewPlan plan = plan(context);
            InterviewPlanDefinition domainPlan = new InterviewPlanDefinition(
                    plan.planId(), plan.planVersion(), plan.topics().stream().map(topic -> new PlannedTopic(
                    topic.topicId(), topic.order(), topic.sourceType(), topic.title(), topic.objective(),
                    topic.capabilityIds(), topic.initialDifficulty())).toList());
            ContractEnvelope<PlanContract.InterviewPlan> contract = new ContractEnvelope<>(
                    "1.0", context.operationId(), context.inputRefs(), ProducerRole.PLANNER,
                    plan, List.of());
            return new PreparationProcessingResult.PlanGenerated(contract, domainPlan,
                    invocation(context, ProducerRole.PLANNER));
        }

        @Override
        public String fixtureId() {
            return "fixture-i4-scripted-offline";
        }

        private void apply(Deque<Outcome> outcomes) {
            if (outcomes.isEmpty()) {
                throw new AssertionError("scripted preparation outcome exhausted");
            }
            Outcome outcome = outcomes.removeFirst();
            if (outcome == Outcome.RETRYABLE_FAILURE) {
                throw new ModelGatewayException(ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE,
                        "scripted recoverable preparation failure");
            }
            if (outcome == Outcome.PERMANENT_FAILURE) {
                throw new ModelGatewayException(ModelErrorCategory.MODEL_REQUEST_INVALID,
                        "scripted permanent preparation failure");
            }
        }

        private ResumeContract.Profile profile(PreparationProcessingContext context, ResumeContract.Input input) {
            int start = input.sanitizedResumeText().indexOf("Java");
            ResumeContract.SourceEvidence evidence = new ResumeContract.SourceEvidence(
                    "evidence-project", "Java", start, start + 4);
            ResumeContract.Experience project = new ResumeContract.Experience(
                    "experience-project", ExperienceType.PROJECT, "课程预约项目", null,
                    List.of(), List.of(), List.of("事务与重复提交"), List.of(),
                    List.of(evidence.evidenceId()));
            ResumeContract.Technology technology = new ResumeContract.Technology(
                    "technology-java", "Java", List.of("Java"), List.of(evidence.evidenceId()));
            return new ResumeContract.Profile(context.profileId(), context.profileVersion(),
                    List.of(project), List.of(technology), List.of(), List.of(), List.of(), List.of(),
                    List.of(evidence));
        }

        private PlanContract.InterviewPlan plan(PreparationProcessingContext context) {
            List<PlanContract.Topic> topics = new ArrayList<>();
            for (int index = 0; index < 5; index++) {
                boolean project = index < 3;
                topics.add(new PlanContract.Topic(
                        context.topicIds().get(index), index + 1,
                        project ? TopicSourceType.PROJECT : TopicSourceType.INDEPENDENT_FOUNDATION,
                        List.of(new ContractRef(project ? ContractRef.RefType.EXPERIENCE
                                : ContractRef.RefType.CAPABILITY,
                                project ? "experience-project" : "java.language", null)),
                        "离线主题 " + (index + 1), "验证准备链路主题 " + (index + 1),
                        List.of("java.language"), multiTurnDifficulties && index == 3
                                ? Difficulty.INTERMEDIATE : project ? Difficulty.INTERMEDIATE : Difficulty.BASIC,
                        project ? PriorityReasonCode.PROJECT_PRIORITY
                                : PriorityReasonCode.INDEPENDENT_FOUNDATION_FILL,
                        false, null));
            }
            return new PlanContract.InterviewPlan(context.planId(), context.planVersion(), topics);
        }

        private ModelInvocationRecord invocation(PreparationProcessingContext context, ProducerRole role) {
            ModelInvocationMetadata metadata = new ModelInvocationMetadata(
                    "SCRIPTED", "offline", "offline-v1", "scripted-i4", "scripted-i4",
                    "model-config-i4", "prompt-i4-v1", "1.0",
                    "response-" + role.name() + '-' + context.attemptIndex(), "stop",
                    new ModelTokenUsage(10, 5, 15), NOW, NOW.plusMillis(5),
                    context.attemptIndex(), 200, null);
            return new ModelInvocationRecord(
                    "invocation-" + role.name() + '-' + context.attemptIndex(),
                    context.sessionId(), context.preparationWorkId(), role, metadata, null,
                    context.inputRefs());
        }
    }

    private static final class TestRig {
        private final DriverManagerDataSource dataSource;
        private final JdbcInterviewStore store;
        private final AuditTrailIntegrityVerifier verifier;
        private final InterviewRecoveryService recovery;
        private final PersistentInterviewPreparationService service;
        private final InterviewJourneyService journey;
        private boolean closed;

        private TestRig(String databaseUrl, String namespace,
                        PreparationProcessingGateway gateway) throws Exception {
            this(databaseUrl, namespace, gateway, new CapabilityCatalogLoader()
                    .loadClasspath("/capabilities/java-backend-campus-v1.yaml"), CLOCK);
        }

        private TestRig(String databaseUrl, String namespace,
                        PreparationProcessingGateway gateway, CapabilityCatalog catalog) throws Exception {
            this(databaseUrl, namespace, gateway, catalog, CLOCK);
        }

        private TestRig(String databaseUrl, String namespace,
                        PreparationProcessingGateway gateway, CapabilityCatalog catalog, Clock clock) {
            this(databaseUrl, namespace, gateway, catalog, clock, new JourneyTurnGateway());
        }

        private TestRig(String databaseUrl, String namespace,
                        PreparationProcessingGateway gateway, CapabilityCatalog catalog, Clock clock,
                        TurnProcessingGateway turnGateway) {
            dataSource = new DriverManagerDataSource(databaseUrl, "sa", "");
            PersistenceJsonCodec codec = new PersistenceJsonCodec();
            InterviewInvariantChecker invariants = new InterviewInvariantChecker();
            store = new JdbcInterviewStore(dataSource, codec);
            store.initializeSchema();
            verifier = new AuditTrailIntegrityVerifier(store, codec, invariants);
            recovery = new InterviewRecoveryService(store, verifier, clock);
            service = new PersistentInterviewPreparationService(
                    new InterviewEngine(), invariants, store, codec, verifier, gateway,
                    new ResumeSanitizer(), new LanguageHintDetector(), catalog,
                    new SequentialIdentifiers(namespace), clock,
                    new DataSourceTransactionManager(dataSource), ignored -> { });
            InterviewInvariantChecker turnInvariants = new InterviewInvariantChecker();
            DecisionPolicy decisionPolicy = new DecisionPolicy();
            QuestionPolicy questionPolicy = new QuestionPolicy();
            PersistentInterviewApplicationService interview = new PersistentInterviewApplicationService(
                    new InterviewEngine(decisionPolicy, questionPolicy, new TopicResultProjector(), turnInvariants),
                    decisionPolicy, questionPolicy, turnInvariants, store, codec, verifier,
                    turnGateway, TurnFailureInjector.NONE, new SequentialIdentifiers(namespace + "-turn"),
                    clock, new DataSourceTransactionManager(dataSource));
            journey = new InterviewJourneyService(service, interview, recovery, store);
        }

        private String allPersistedText() {
            JdbcTemplate jdbc = new JdbcTemplate(dataSource);
            StringBuilder combined = new StringBuilder();
            List<Map<String, Object>> columns = jdbc.queryForList("""
                    SELECT TABLE_NAME, COLUMN_NAME
                    FROM INFORMATION_SCHEMA.COLUMNS
                    WHERE TABLE_SCHEMA='PUBLIC'
                      AND DATA_TYPE IN ('CHARACTER VARYING', 'CHARACTER', 'CHARACTER LARGE OBJECT')
                    ORDER BY TABLE_NAME, ORDINAL_POSITION
                    """);
            for (Map<String, Object> column : columns) {
                String table = column.get("TABLE_NAME").toString();
                String name = column.get("COLUMN_NAME").toString();
                jdbc.query("SELECT " + name + " FROM " + table, resultSet -> {
                    String value = resultSet.getString(1);
                    if (value != null) {
                        combined.append(value).append('\n');
                    }
                });
            }
            return combined.toString();
        }

        private void shutdown() {
            if (!closed) {
                store.shutdown();
                closed = true;
            }
        }
    }

    private static final class JourneyTurnGateway implements TurnProcessingGateway {
        private int questionNumber;

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session,
                                         InterviewAnswer answer, QuestionAssessmentPlan assessmentPlan) {
            return new EvaluationResult(new AnswerEvaluation(AnswerStatus.NORMAL, Relevance.RELEVANT,
                    Correctness.CORRECT, Completeness.COMPLETE, AnswerDepth.EXPECTED,
                    EvaluationConfidence.HIGH, CoverageAssessment.SUFFICIENT,
                    List.of(), List.of(), List.of(), List.of()));
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context, InterviewSession session,
                                                        FinalActionDecision decision, SafeFollowUpCue safeCue) {
            questionNumber++;
            InterviewQuestion question = new InterviewQuestion("i6-question-" + questionNumber,
                    "请说明第 " + questionNumber + " 项 Java 设计？", QuestionKind.MAIN, QuestionTrigger.SWITCH_TOPIC,
                    decision.nextTopicId(), decision.difficultyAfter(), List.of("CAPABILITY:java.language"),
                    List.of("CAPABILITY:java.language"));
            QuestionAssessmentPlanDraft.CriterionDraft criterion = new QuestionAssessmentPlanDraft.CriterionDraft(
                    "说明核心机制", "java.language", SafeFocusDimension.MECHANISM);
            return new GeneratedQuestionResult(new QuestionBundleDraft(question,
                    new QuestionAssessmentPlanDraft(List.of(criterion), List.of())));
        }

        @Override
        public String fixtureId() {
            return "fixture-i6-scripted-offline";
        }
    }

    private static final class MultiTurnJourneyGateway implements TurnProcessingGateway {
        private int questionNumber;

        @Override
        public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session,
                                         InterviewAnswer answer, QuestionAssessmentPlan assessmentPlan) {
            String text = answer.answerText();
            if (session.currentTopic().definition().order() == 4 || text.contains("不知道")) {
                return new EvaluationResult(new AnswerEvaluation(AnswerStatus.DO_NOT_KNOW, Relevance.RELEVANT,
                        Correctness.UNKNOWN, Completeness.INSUFFICIENT, AnswerDepth.UNKNOWN,
                        EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT,
                        List.of(), List.of(), List.of(), List.of()));
            }
            if (text.contains("优化以后")) {
                return new EvaluationResult(ambiguousEvaluation());
            }
            if (text.contains("还没有说明") || text.contains("没有说明") || text.contains("没说明")) {
                AssessmentCriterion criterion = assessmentPlan.requiredCriteria().getFirst();
                return new EvaluationResult(missingRequiredEvaluation(criterion));
            }
            if (text.contains("并发读写")) {
                return new EvaluationResult(coveredEvaluation());
            }
            if (text.contains("删除失败会重试")) {
                return new EvaluationResult(new AnswerEvaluation(AnswerStatus.NORMAL, Relevance.RELEVANT,
                        Correctness.CORRECT, Completeness.COMPLETE, AnswerDepth.DEEP,
                        EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT,
                        List.of(), List.of(), List.of(), List.of()));
            }
            if (text.contains("P95")) {
                AssessmentCriterion criterion = assessmentPlan.requiredCriteria().getFirst();
                return new EvaluationResult(missingRequiredEvaluation(criterion));
            }
            return new EvaluationResult(coveredEvaluation());
        }

        @Override
        public GeneratedQuestionResult generateQuestion(TurnProcessingContext context, InterviewSession session,
                                                        FinalActionDecision decision, SafeFollowUpCue safeCue) {
            questionNumber++;
            boolean switched = decision.finalAction() == DynamicAction.SWITCH_TOPIC;
            InterviewQuestion question = new InterviewQuestion("mt-question-" + questionNumber,
                    "离线多轮验收题目 " + questionNumber + "？",
                    switched ? QuestionKind.MAIN : QuestionKind.DYNAMIC_FOLLOW_UP,
                    switched ? QuestionTrigger.SWITCH_TOPIC : triggerFor(decision.finalAction()),
                    switched ? decision.nextTopicId() : session.currentTopic().definition().topicId(),
                    decision.difficultyAfter(), List.of("CAPABILITY:java.language"),
                    List.of("CAPABILITY:java.language"));
            return new GeneratedQuestionResult(new QuestionBundleDraft(question,
                    new QuestionAssessmentPlanDraft(List.of(new QuestionAssessmentPlanDraft.CriterionDraft(
                            "说明离线验收中的机制", "java.language", SafeFocusDimension.MECHANISM)), List.of())));
        }

        @Override
        public String fixtureId() {
            return "fixture-i6-multi-turn-scripted-offline";
        }

        private AnswerEvaluation missingRequiredEvaluation(AssessmentCriterion criterion) {
            return new AnswerEvaluation(AnswerStatus.NORMAL, Relevance.RELEVANT, Correctness.CORRECT,
                    Completeness.PARTIAL, AnswerDepth.EXPECTED, EvaluationConfidence.HIGH,
                    CoverageAssessment.INSUFFICIENT, List.of(), List.of(new EvaluationMissingPoint("missing-1",
                    "scripted required gap", "java.language", criterion.criterionId())), List.of(), List.of());
        }

        private AnswerEvaluation ambiguousEvaluation() {
            return new AnswerEvaluation(AnswerStatus.NORMAL, Relevance.RELEVANT, Correctness.UNKNOWN,
                    Completeness.UNKNOWN, AnswerDepth.UNKNOWN, EvaluationConfidence.HIGH,
                    CoverageAssessment.INSUFFICIENT, List.of(), List.of(), List.of(), List.of(),
                    AnswerInterpretability.AMBIGUOUS, DifficultyFit.UNKNOWN,
                    List.of(new EvaluationClarificationNeed("clarify-1", null, "scripted ambiguity",
                            ClarificationJudgmentImpact.BLOCKS_EVALUATION)));
        }

        private AnswerEvaluation coveredEvaluation() {
            return new AnswerEvaluation(AnswerStatus.NORMAL, Relevance.RELEVANT, Correctness.CORRECT,
                    Completeness.COMPLETE, AnswerDepth.EXPECTED, EvaluationConfidence.HIGH,
                    CoverageAssessment.SUFFICIENT, List.of(), List.of(), List.of(), List.of());
        }

        private QuestionTrigger triggerFor(DynamicAction action) {
            return switch (action) {
                case CLARIFY -> QuestionTrigger.CLARIFY_MEANING;
                case FOLLOW_UP -> QuestionTrigger.FILL_REQUIRED_GAP;
                case DEEPEN -> QuestionTrigger.ADD_CONSTRAINT;
                case SIMPLIFY -> QuestionTrigger.CHECK_PREREQUISITE;
                case SWITCH_TOPIC -> QuestionTrigger.SWITCH_TOPIC;
            };
        }
    }

    private static final class JourneyOfflineSession implements MultiTurnOfflineSession {
        private final InterviewJourneyService journey;
        private final JdbcInterviewStore store;
        private InterviewJourney current;
        private int commandNumber;

        private JourneyOfflineSession(InterviewJourneyService journey, JdbcInterviewStore store) {
            this.journey = journey;
            this.store = store;
            current = journey.create(new InterviewJourneyCommands.Create(SESSION_ID, RESUME, JD, "mt-create"));
        }

        @Override
        public void start() {
            current = journey.start(new InterviewJourneyCommands.Start(SESSION_ID, current.session().sessionVersion(), "mt-start"));
        }

        @Override
        public void alignTo(int topicOrder, String questionKind) {
            while (current.session().currentTopic().definition().order() < topicOrder) {
                current = journey.skipQuestion(new InterviewJourneyCommands.SkipQuestion(SESSION_ID,
                        current.session().sessionVersion(), current.session().currentQuestion().questionId(),
                        "mt-prelude-skip-" + ++commandNumber, "mt-prelude-key-" + commandNumber));
            }
            assertThat(current.session().currentTopic().definition().order())
                    .as("expected topic %s but previous decision was %s", topicOrder,
                            current.session().turns().isEmpty() ? "none"
                                    : current.session().turns().getLast().decision().finalAction()
                                    + "/" + current.session().turns().getLast().decision().difficultyBefore()
                                    + "->" + current.session().turns().getLast().decision().difficultyAfter())
                    .isEqualTo(topicOrder);
            assertThat(current.session().currentQuestion().questionKind().name()).isEqualTo(questionKind);
        }

        @Override
        public StepActual submit(String answer) {
            long version = current.session().sessionVersion();
            current = journey.submitAnswer(new InterviewJourneyCommands.SubmitAnswer(SESSION_ID, version,
                    current.session().currentQuestion().questionId(), "mt-answer-" + ++commandNumber, answer,
                    "mt-answer-key-" + commandNumber));
            TurnRecord turn = current.session().turns().getLast();
            boolean frozen = current.session().currentQuestion() != null
                    && store.findQuestionBundle(SESSION_ID, current.session().currentQuestion().questionId())
                    .map(bundle -> bundle.canonicalSha256() != null && !bundle.canonicalSha256().isBlank()).orElse(false);
            return new StepActual(turn.decision().finalAction().name(), turn.decision().difficultyAfter().name(),
                    current.session().sessionVersion() > version, frozen);
        }

        @Override
        public RecoveryActual recover() {
            return new RecoveryActual(journey.current(SESSION_ID).equals(current));
        }

        @Override
        public TerminalActual terminate() {
            current = journey.terminate(new InterviewJourneyCommands.Terminate(SESSION_ID,
                    current.session().sessionVersion(), "mt-terminate"));
            return new TerminalActual(current.phase().name(), current.terminalResult().endReason().name(),
                    current.terminalResult().totalQuestionCount(), current.terminalResult() != null);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant current) {
            this.current = current;
        }

        private void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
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
            return prefix + '-' + namespace + '-' + sequence.incrementAndGet();
        }
    }
}

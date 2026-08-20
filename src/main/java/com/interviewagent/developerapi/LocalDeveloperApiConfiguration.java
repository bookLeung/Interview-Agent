package com.interviewagent.developerapi;

import com.interviewagent.adapter.input.LanguageHintDetector;
import com.interviewagent.adapter.input.ResumeSanitizer;
import com.interviewagent.adapter.model.ModelBackedPreparationGateway;
import com.interviewagent.adapter.model.ModelBackedTurnProcessingGateway;
import com.interviewagent.adapter.model.mimo.MimoEnvironmentConfig;
import com.interviewagent.adapter.model.mimo.MimoModelConfig;
import com.interviewagent.adapter.model.mimo.MimoOpenAiModelGateway;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.application.*;
import com.interviewagent.application.journey.InterviewJourneyService;
import com.interviewagent.application.preparation.*;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogLoader;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.*;
import com.interviewagent.model.gateway.*;
import com.interviewagent.persistence.*;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 本地开发 HTTP 入口的离线装配。它只使用内存 H2 与确定性脚本适配器，
 * 不读取环境变量、不读取密钥且不访问网络；并不代表真实模型验收。
 */
@Configuration(proxyBeanMethods = false)
public class LocalDeveloperApiConfiguration {
    @Bean
    DataSource developerApiDataSource(
            @Value("${interview.datasource.url:jdbc:h2:file:./data/interview-agent;AUTO_SERVER=TRUE;MODE=PostgreSQL}")
            String url) {
        return new DriverManagerDataSource(url, "sa", "");
    }

    @Bean
    PersistenceJsonCodec persistenceJsonCodec() {
        return new PersistenceJsonCodec();
    }

    @Bean
    JdbcInterviewStore jdbcInterviewStore(DataSource developerApiDataSource,
                                          PersistenceJsonCodec persistenceJsonCodec) {
        JdbcInterviewStore store = new JdbcInterviewStore(developerApiDataSource, persistenceJsonCodec);
        store.initializeSchema();
        return store;
    }

    @Bean
    InterviewJourneyService interviewJourneyService(DataSource developerApiDataSource,
                                                     PersistenceJsonCodec codec,
                                                     JdbcInterviewStore store,
                                                     @Value("${interview.model.provider:scripted}") String provider) throws Exception {
        Clock clock = Clock.systemUTC();
        IdentifierGenerator ids = "mimo".equalsIgnoreCase(provider)
                ? new UuidIdentifierGenerator() : new LocalIdentifiers();
        InterviewInvariantChecker invariants = new InterviewInvariantChecker();
        AuditTrailIntegrityVerifier verifier = new AuditTrailIntegrityVerifier(store, codec, invariants);
        DataSourceTransactionManager transactions = new DataSourceTransactionManager(developerApiDataSource);
        CapabilityCatalog catalog = new CapabilityCatalogLoader().loadClasspath("/capabilities/java-backend-campus-v1.yaml");
        PreparationProcessingGateway preparationGateway;
        TurnProcessingGateway turnGateway;
        if ("mimo".equalsIgnoreCase(provider)) {
            MimoModelConfig modelConfig = MimoEnvironmentConfig.fromProcessEnvironment();
            MimoOpenAiModelGateway modelGateway = new MimoOpenAiModelGateway(modelConfig, clock);
            StructuredPromptTemplates prompts = new StructuredPromptTemplates();
            StructuredOutputProcessor processor = new StructuredOutputProcessor();
            JdbcModelInvocationRecorder recorder = new JdbcModelInvocationRecorder(store);
            preparationGateway = new ModelBackedPreparationGateway(
                    modelGateway, prompts, processor, recorder, ids);
            turnGateway = new ModelBackedTurnProcessingGateway(
                    modelGateway, prompts, processor, recorder, ids, modelConfig.modelConfigVersion());
        } else if ("scripted".equalsIgnoreCase(provider)) {
            preparationGateway = new LocalPreparationGateway();
            turnGateway = new LocalTurnGateway();
        } else {
            throw new IllegalArgumentException("interview.model.provider only supports scripted or mimo");
        }
        PersistentInterviewPreparationService preparation = new PersistentInterviewPreparationService(
                new InterviewEngine(), invariants, store, codec, verifier, preparationGateway,
                new ResumeSanitizer(), new LanguageHintDetector(), catalog, ids, clock, transactions);
        DecisionPolicy decisions = new DecisionPolicy();
        QuestionPolicy questions = new QuestionPolicy();
        PersistentInterviewApplicationService interview = new PersistentInterviewApplicationService(
                new InterviewEngine(decisions, questions, new TopicResultProjector(), invariants), decisions, questions,
                invariants, store, codec, verifier, turnGateway, TurnFailureInjector.NONE, ids, clock, transactions);
        return new InterviewJourneyService(preparation, interview, new InterviewRecoveryService(store, verifier, clock), store);
    }

    private static final class LocalIdentifiers implements IdentifierGenerator {
        private final AtomicLong serial = new AtomicLong();
        @Override public String nextId(String prefix) { return prefix + "-local-" + serial.incrementAndGet(); }
    }

    private static final class LocalPreparationGateway implements PreparationProcessingGateway {
        @Override
        public PreparationProcessingResult.ResumeParsed parseResume(PreparationProcessingContext context,
                                                                     ResumeContract.Input input, CapabilityCatalog ignored) {
            int offset = Math.max(0, input.sanitizedResumeText().indexOf("Java"));
            ResumeContract.SourceEvidence evidence = new ResumeContract.SourceEvidence("evidence-local", "Java", offset, offset + 4);
            ResumeContract.Profile profile = new ResumeContract.Profile(context.profileId(), context.profileVersion(),
                    List.of(new ResumeContract.Experience("experience-local", ExperienceType.PROJECT, "本地开发经历", null,
                            List.of(), List.of(), List.of("Java 后端开发"), List.of(), List.of(evidence.evidenceId()))),
                    List.of(new ResumeContract.Technology("technology-java", "Java", List.of("Java"), List.of(evidence.evidenceId()))),
                    List.of(), List.of(), List.of(), List.of(), List.of(evidence));
            return new PreparationProcessingResult.ResumeParsed(new ContractEnvelope<>("1.0", context.operationId(),
                    context.inputRefs(), ProducerRole.RESUME_PARSER, profile, List.of()), invocation(context, ProducerRole.RESUME_PARSER));
        }

        @Override
        public PreparationProcessingResult.PlanGenerated generatePlan(PreparationProcessingContext context, PlanContract.Input input,
                                                                       ResumeContract.Profile profile, CapabilityCatalog ignored) {
            List<PlanContract.Topic> topics = java.util.stream.IntStream.range(0, 5).mapToObj(index -> new PlanContract.Topic(
                    context.topicIds().get(index), index + 1, index < 3 ? TopicSourceType.PROJECT : TopicSourceType.INDEPENDENT_FOUNDATION,
                    List.of(new ContractRef(index < 3 ? ContractRef.RefType.EXPERIENCE : ContractRef.RefType.CAPABILITY,
                            index < 3 ? "experience-local" : "java.language", null)),
                    "本地离线主题 " + (index + 1), "验证本地开发流程", List.of("java.language"),
                    index < 3 ? Difficulty.INTERMEDIATE : Difficulty.BASIC,
                    index < 3 ? PriorityReasonCode.PROJECT_PRIORITY : PriorityReasonCode.INDEPENDENT_FOUNDATION_FILL, false, null)).toList();
            PlanContract.InterviewPlan plan = new PlanContract.InterviewPlan(context.planId(), context.planVersion(), topics);
            InterviewPlanDefinition domain = new InterviewPlanDefinition(plan.planId(), plan.planVersion(), topics.stream()
                    .map(topic -> new PlannedTopic(topic.topicId(), topic.order(), topic.sourceType(), topic.title(), topic.objective(),
                            topic.capabilityIds(), topic.initialDifficulty())).toList());
            return new PreparationProcessingResult.PlanGenerated(new ContractEnvelope<>("1.0", context.operationId(),
                    context.inputRefs(), ProducerRole.PLANNER, plan, List.of()), domain, invocation(context, ProducerRole.PLANNER));
        }

        @Override public String fixtureId() { return "local-developer-api-scripted-v1"; }

        private static ModelInvocationRecord invocation(PreparationProcessingContext context, ProducerRole role) {
            Instant now = Instant.now();
            ModelInvocationMetadata metadata = new ModelInvocationMetadata("SCRIPTED", "offline", "offline-v1", "local-scripted",
                    "local-scripted", "local-developer-api-v1", "none", "1.0", "local-response", "stop",
                    new ModelTokenUsage(0, 0, 0), now, now, context.attemptIndex(), 200, null);
            return new ModelInvocationRecord("invocation-" + context.operationId() + '-' + role.name(), context.sessionId(), context.preparationWorkId(), role,
                    metadata, null, context.inputRefs());
        }
    }

    private static final class LocalTurnGateway implements TurnProcessingGateway {
        private final AtomicLong questions = new AtomicLong();
        @Override public EvaluationResult evaluate(TurnProcessingContext context, InterviewSession session, InterviewAnswer answer,
                                                   QuestionAssessmentPlan assessmentPlan) {
            return new EvaluationResult(new AnswerEvaluation(AnswerStatus.NORMAL, Relevance.RELEVANT, Correctness.CORRECT,
                    Completeness.COMPLETE, AnswerDepth.EXPECTED, EvaluationConfidence.HIGH, CoverageAssessment.SUFFICIENT,
                    List.of(), List.of(), List.of(), List.of()));
        }
        @Override public GeneratedQuestionResult generateQuestion(TurnProcessingContext context, InterviewSession session,
                                                                  FinalActionDecision decision, SafeFollowUpCue cue) {
            long number = questions.incrementAndGet();
            InterviewQuestion question = new InterviewQuestion("question-local-" + number, "请说明本地离线主题 " + number + " 的实现思路？",
                    QuestionKind.MAIN, QuestionTrigger.SWITCH_TOPIC, decision.nextTopicId(), decision.difficultyAfter(),
                    List.of("CAPABILITY:java.language"), List.of("CAPABILITY:java.language"));
            QuestionAssessmentPlanDraft draft = new QuestionAssessmentPlanDraft(List.of(
                    new QuestionAssessmentPlanDraft.CriterionDraft("说明核心机制", "java.language", SafeFocusDimension.MECHANISM)), List.of());
            return new GeneratedQuestionResult(new QuestionBundleDraft(question, draft));
        }
        @Override public String fixtureId() { return "local-developer-api-scripted-v1"; }
    }
}

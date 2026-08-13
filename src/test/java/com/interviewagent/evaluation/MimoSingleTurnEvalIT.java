package com.interviewagent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.interviewagent.adapter.model.ModelBackedTurnProcessingGateway;
import com.interviewagent.adapter.model.mimo.MimoEnvironmentConfig;
import com.interviewagent.adapter.model.mimo.MimoModelConfig;
import com.interviewagent.adapter.model.mimo.MimoOpenAiModelGateway;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogLoader;
import com.interviewagent.evaluation.mimo.MimoBudgetedModelGateway;
import com.interviewagent.model.contract.JsonContractSchemaValidator;
import com.interviewagent.model.gateway.ModelInvocationRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Explicit, independently budgeted MiMo I5 v2 evaluation. It is excluded from default Maven
 * discovery and only selected by the real-mimo-eval profile.
 */
class MimoSingleTurnEvalIT {
    private static final String BUDGET_ENVIRONMENT_VARIABLE = "I5_MIMO_MAX_BUDGET_USD";

    @Test
    void frozenGoldenSetRunsThreeTimesAndWritesReviewableMimoReports() throws Exception {
        assertThat(System.getProperty("interview.real-model.enabled")).isEqualTo("true");
        Path datasetPath = Path.of("eval/single-turn/cases.v2.json");
        Path schemaPath = Path.of("eval/single-turn/single-turn-dataset.v2.schema.json");
        JsonContractSchemaValidator schema = new JsonContractSchemaValidator();
        assertThat(schema.validate(schemaPath, datasetPath)).isEmpty();

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        SingleTurnEvalDatasetV2 dataset = mapper.readValue(datasetPath.toFile(), SingleTurnEvalDatasetV2.class);
        dataset.requireFrozenForPaidRun();
        CapabilityCatalog catalog = new CapabilityCatalogLoader()
                .loadClasspath("/capabilities/java-backend-campus-v1.yaml");
        assertThat(new EvaluationAssetValidator().validateSingleTurnDatasetV2(
                mapper.readTree(datasetPath.toFile()), catalog)).isEmpty();

        Map<String, String> environment = System.getenv();
        MimoModelConfig modelConfig = MimoEnvironmentConfig.from(environment);
        BigDecimal budgetUsd = new BigDecimal(environment.getOrDefault(BUDGET_ENVIRONMENT_VARIABLE, "1.00"));
        Clock clock = Clock.systemUTC();
        String runId = "i5-mimo-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(ZoneOffset.UTC).format(Instant.now(clock));
        EvaluationReportWriterV2 reportWriter = new EvaluationReportWriterV2();
        Path reportDirectory = reportWriter.startNew(Path.of("eval/reports"), runId);
        MimoBudgetedModelGateway budgeted = new MimoBudgetedModelGateway(
                new MimoOpenAiModelGateway(modelConfig, clock), budgetUsd,
                snapshot -> writeMimoUsdBudgetCheckpoint(mapper, reportDirectory, snapshot));
        List<ModelInvocationRecord> failures = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger identifiers = new AtomicInteger();
        ModelBackedTurnProcessingGateway turnGateway = new ModelBackedTurnProcessingGateway(
                budgeted, new StructuredPromptTemplates(), new StructuredOutputProcessor(), failures::add,
                prefix -> prefix + "-i5-mimo-" + identifiers.incrementAndGet(),
                modelConfig.modelConfigVersion());
        SingleTurnModelEvaluationRunnerV2 runner = new SingleTurnModelEvaluationRunnerV2(
                turnGateway, clock, failures);
        var config = new SingleTurnModelEvaluationRunnerV2.RunConfig(runId,
                EvaluationDatasetHash.sha256(datasetPath), "MIMO", "global", modelConfig.model(),
                modelConfig.modelConfigVersion(),
                List.of(StructuredPromptTemplates.EVALUATION_PROMPT_VERSION,
                        StructuredPromptTemplates.QUESTION_PROMPT_VERSION), 3);

        SingleTurnEvalRunV2 run = runner.run(dataset, config,
                budgeted.toI5ReportBudgetSnapshot(), budgeted::toI5ReportBudgetSnapshot,
                checkpoint -> {
                    reportWriter.writeCheckpoint(reportDirectory, checkpoint);
                    reportWriter.writeBudgetCheckpoint(reportDirectory, budgeted.toI5ReportBudgetSnapshot());
                    System.out.printf("I5 provider=MIMO progress=%d/%d costUsd=%s budgetUsd=%s%n",
                            checkpoint.metrics().completedRuns(), checkpoint.metrics().expectedRuns(),
                            budgeted.snapshot().estimatedActualCostUsd(), budgeted.snapshot().budgetUsd());
                });
        reportWriter.writeBudgetCheckpoint(reportDirectory, budgeted.toI5ReportBudgetSnapshot());
        reportWriter.writeFinal(reportDirectory, run);
        assertThat(schema.validate(Path.of("eval/reports/single-turn-run.v2.schema.json"),
                reportDirectory.resolve("details.v2.json"))).isEmpty();
        System.out.printf("I5 v2 provider=MIMO model=%s report=%s completed=%d/%d structure=%s facts=%s "
                        + "decision=%s hard=%s costUsd=%s budgetUsd=%s%n",
                modelConfig.model(), reportDirectory, run.metrics().completedRuns(), run.metrics().expectedRuns(),
                run.metrics().structuralSuccessRate(), run.metrics().factFieldAccuracy(),
                run.metrics().deterministicDecisionMatchRate(), run.metrics().hardRulePassRate(),
                budgeted.snapshot().estimatedActualCostUsd(), budgeted.snapshot().budgetUsd());

        assertThat(run.metrics().completedRuns()).isEqualTo(run.metrics().expectedRuns());
        assertThat(run.metrics().structuralThresholdPassed()).isTrue();
        assertThat(run.metrics().decisionThresholdPassed()).isTrue();
        assertThat(run.metrics().hardRuleThresholdPassed()).isTrue();
        assertThat(run.metrics().semanticThresholdPassed()).isNull();
        assertThat(run.metrics().factThresholdPassed()).isTrue();
        assertThat(run.metrics().purposeThresholdPassed()).isNull();
        assertThat(run.metrics().degenerateAlwaysSwitch()).isFalse();
    }

    private static void writeMimoUsdBudgetCheckpoint(ObjectMapper mapper, Path reportDirectory,
                                                     MimoBudgetedModelGateway.BudgetSnapshot snapshot) {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(
                    reportDirectory.resolve("mimo-usd-budget.checkpoint.json").toFile(), snapshot);
        } catch (Exception exception) {
            throw new IllegalStateException("cannot write MiMo USD budget checkpoint", exception);
        }
    }
}

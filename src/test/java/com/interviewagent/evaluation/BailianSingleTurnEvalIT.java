package com.interviewagent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.interviewagent.adapter.model.ModelBackedTurnProcessingGateway;
import com.interviewagent.adapter.model.bailian.BailianEnvironmentConfig;
import com.interviewagent.adapter.model.bailian.BailianModelConfig;
import com.interviewagent.adapter.model.bailian.BailianOpenAiModelGateway;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogLoader;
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

/** Explicit paid I5 suite. Excluded from default discovery and guarded by a frozen dataset and CNY fuse. */
class BailianSingleTurnEvalIT {
    @Test
    void frozenGoldenSetRunsThreeTimesAndWritesReviewableReports() throws Exception {
        assertThat(System.getProperty("interview.real-model.enabled")).isEqualTo("true");
        Path datasetPath = Path.of("eval/single-turn/cases.v2.json");
        Path schemaPath = Path.of("eval/single-turn/single-turn-dataset.v2.schema.json");
        JsonContractSchemaValidator schema = new JsonContractSchemaValidator();
        assertThat(schema.validate(schemaPath, datasetPath)).isEmpty();

        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        SingleTurnEvalDatasetV2 dataset = mapper.readValue(
                datasetPath.toFile(), SingleTurnEvalDatasetV2.class);
        dataset.requireFrozenForPaidRun();
        CapabilityCatalog catalog = new CapabilityCatalogLoader()
                .loadClasspath("/capabilities/java-backend-campus-v1.yaml");
        assertThat(new EvaluationAssetValidator().validateSingleTurnDatasetV2(
                mapper.readTree(datasetPath.toFile()), catalog)).isEmpty();

        Map<String, String> environment = System.getenv();
        BailianModelConfig modelConfig = BailianEnvironmentConfig.from(environment);
        BigDecimal budget = new BigDecimal(environment.getOrDefault("I5_MAX_BUDGET_CNY", "4.99"));
        Clock clock = Clock.systemUTC();
        String runId = "i5-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(ZoneOffset.UTC).format(Instant.now(clock));
        EvaluationReportWriterV2 reportWriter = new EvaluationReportWriterV2();
        Path reportDirectory = reportWriter.startNew(Path.of("eval/reports"), runId);
        BudgetedModelGateway budgeted = new BudgetedModelGateway(
                new BailianOpenAiModelGateway(modelConfig, clock), budget,
                snapshot -> reportWriter.writeBudgetCheckpoint(reportDirectory, snapshot));
        List<ModelInvocationRecord> failures = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger identifiers = new AtomicInteger();
        ModelBackedTurnProcessingGateway turnGateway = new ModelBackedTurnProcessingGateway(
                budgeted, new StructuredPromptTemplates(), new StructuredOutputProcessor(), failures::add,
                prefix -> prefix + "-i5-" + identifiers.incrementAndGet());
        SingleTurnModelEvaluationRunnerV2 runner = new SingleTurnModelEvaluationRunnerV2(
                turnGateway, clock, failures);
        var config = new SingleTurnModelEvaluationRunnerV2.RunConfig(runId,
                EvaluationDatasetHash.sha256(datasetPath), "BAILIAN",
                modelConfig.region(), modelConfig.model(), modelConfig.modelConfigVersion(),
                List.of(StructuredPromptTemplates.EVALUATION_PROMPT_VERSION,
                        StructuredPromptTemplates.QUESTION_PROMPT_VERSION), 3);

        SingleTurnEvalRunV2 run = runner.run(dataset, config, budgeted.snapshot(), budgeted::snapshot,
                checkpoint -> {
                    reportWriter.writeCheckpoint(reportDirectory, checkpoint);
                    System.out.printf("I5 progress=%d/%d costCny=%s%n",
                            checkpoint.metrics().completedRuns(), checkpoint.metrics().expectedRuns(),
                            checkpoint.budget().estimatedActualCostCny());
                });
        reportWriter.writeFinal(reportDirectory, run);
        assertThat(schema.validate(Path.of("eval/reports/single-turn-run.v2.schema.json"),
                reportDirectory.resolve("details.v2.json"))).isEmpty();
        System.out.printf("I5 v2 report=%s completed=%d/%d structure=%s facts=%s decision=%s hard=%s costCny=%s%n",
                reportDirectory, run.metrics().completedRuns(), run.metrics().expectedRuns(),
                run.metrics().structuralSuccessRate(), run.metrics().factFieldAccuracy(),
                run.metrics().deterministicDecisionMatchRate(),
                run.metrics().hardRulePassRate(), run.budget().estimatedActualCostCny());

        assertThat(run.metrics().completedRuns()).isEqualTo(run.metrics().expectedRuns());
        assertThat(run.metrics().structuralThresholdPassed()).isTrue();
        assertThat(run.metrics().decisionThresholdPassed()).isTrue();
        assertThat(run.metrics().hardRuleThresholdPassed()).isTrue();
        assertThat(run.metrics().semanticThresholdPassed()).isNull();
        assertThat(run.metrics().factThresholdPassed()).isTrue();
        assertThat(run.metrics().purposeThresholdPassed()).isNull();
        assertThat(run.metrics().degenerateAlwaysSwitch()).isFalse();
    }
}

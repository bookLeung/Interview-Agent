package com.interviewagent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.interviewagent.adapter.model.ModelBackedTurnProcessingGateway;
import com.interviewagent.adapter.model.mimo.MimoEnvironmentConfig;
import com.interviewagent.adapter.model.mimo.MimoModelConfig;
import com.interviewagent.adapter.model.mimo.MimoOpenAiModelGateway;
import com.interviewagent.adapter.model.structured.StructuredOutputProcessor;
import com.interviewagent.adapter.model.structured.StructuredPromptTemplates;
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

/** Explicit paid diagnostic sample; it is intentionally distinct from the formal frozen 25 x 3 run. */
class MimoDiagnosticSampleEvalIT {
    private static final String BUDGET_ENVIRONMENT_VARIABLE = "I5_MIMO_DIAGNOSTIC_MAX_BUDGET_USD";
    private static final String EVALUATION_ONLY_PROPERTY = "i5.mimo.diagnostic.evaluation-only";
    private static final List<String> SAMPLE_CASE_IDS = List.of(
            // Historical structural failures, preserving their observed frequency (9 total).
            "ST2-002", "ST2-005", "ST2-019", "ST2-019", "ST2-019", "ST2-020", "ST2-020", "ST2-021", "ST2-024",
            // High decision-drift representatives (10 total).
            "ST2-001", "ST2-003", "ST2-007", "ST2-011", "ST2-014", "ST2-016", "ST2-018", "ST2-021", "ST2-022", "ST2-023");

    @Test
    void diagnosticSampleRunsOncePerSelectedFrozenCaseAndWritesAnIsolatedReport() throws Exception {
        assertThat(System.getProperty("interview.real-model.enabled")).isEqualTo("true");
        Path datasetPath = Path.of("eval/single-turn/cases.v2.json");
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        SingleTurnEvalDatasetV2 full = mapper.readValue(datasetPath.toFile(), SingleTurnEvalDatasetV2.class);
        full.requireFrozenForPaidRun();
        assertThat(new EvaluationAssetValidator().validateSingleTurnDatasetV2(
                mapper.readTree(datasetPath.toFile()), new CapabilityCatalogLoader()
                        .loadClasspath("/capabilities/java-backend-campus-v1.yaml"))).isEmpty();

        Map<String, SingleTurnEvalDatasetV2.Case> cases = full.cases().stream()
                .collect(java.util.stream.Collectors.toMap(SingleTurnEvalDatasetV2.Case::caseId, item -> item));
        List<SingleTurnEvalDatasetV2.Case> selected = SAMPLE_CASE_IDS.stream().map(cases::get).toList();
        assertThat(selected).doesNotContainNull();
        SingleTurnEvalDatasetV2 sample = new SingleTurnEvalDatasetV2(full.datasetVersion(), full.datasetStatus(),
                full.contractVersion(), full.goldenSetFrozenAt(), full.freezeApprovedBy(), full.changeLog(), selected);

        MimoModelConfig modelConfig = MimoEnvironmentConfig.from(System.getenv());
        BigDecimal budgetUsd = new BigDecimal(System.getenv().getOrDefault(BUDGET_ENVIRONMENT_VARIABLE, "0.20"));
        boolean evaluationOnly = Boolean.getBoolean(EVALUATION_ONLY_PROPERTY);
        Clock clock = Clock.systemUTC();
        String runId = (evaluationOnly ? "i5-mimo-evaluation-only-" : "i5-mimo-diagnostic-")
                + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .withZone(ZoneOffset.UTC).format(Instant.now(clock));
        EvaluationReportWriterV2 writer = new EvaluationReportWriterV2();
        Path reportDirectory = writer.startNew(Path.of("eval/reports"), runId);
        MimoBudgetedModelGateway budgeted = new MimoBudgetedModelGateway(
                new MimoOpenAiModelGateway(modelConfig, clock), budgetUsd,
                snapshot -> writeUsdCheckpoint(mapper, reportDirectory, snapshot));
        List<ModelInvocationRecord> failures = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger identifiers = new AtomicInteger();
        var gateway = new ModelBackedTurnProcessingGateway(budgeted, new StructuredPromptTemplates(),
                new StructuredOutputProcessor(), failures::add,
                prefix -> prefix + "-i5-mimo-diagnostic-" + identifiers.incrementAndGet(),
                modelConfig.modelConfigVersion());
        var runner = new SingleTurnModelEvaluationRunnerV2(gateway, clock, failures);
        var config = new SingleTurnModelEvaluationRunnerV2.RunConfig(runId,
                EvaluationDatasetHash.sha256(datasetPath), "MIMO", "global", modelConfig.model(),
                modelConfig.modelConfigVersion(), List.of(StructuredPromptTemplates.EVALUATION_PROMPT_VERSION,
                StructuredPromptTemplates.QUESTION_PROMPT_VERSION), 1,
                evaluationOnly ? SingleTurnModelEvaluationRunnerV2.RunMode.DIAGNOSTIC_EVALUATION_ONLY
                        : SingleTurnModelEvaluationRunnerV2.RunMode.DIAGNOSTIC_SAMPLE);
        SingleTurnEvalRunV2 run = runner.run(sample, config, budgeted.toI5ReportBudgetSnapshot(),
                budgeted::toI5ReportBudgetSnapshot, checkpoint -> {
                    writer.writeCheckpoint(reportDirectory, checkpoint);
                    writer.writeBudgetCheckpoint(reportDirectory, budgeted.toI5ReportBudgetSnapshot());
                });
        writer.writeBudgetCheckpoint(reportDirectory, budgeted.toI5ReportBudgetSnapshot());
        writer.writeFinal(reportDirectory, run);
        assertThat(new JsonContractSchemaValidator().validate(Path.of("eval/reports/single-turn-run.v2.schema.json"),
                reportDirectory.resolve("details.v2.json"))).isEmpty();
        assertThat(run.metrics().completedRuns()).isEqualTo(19);
        System.out.printf("MiMo I5 diagnostic report=%s completed=%d/%d structure=%s facts=%s decision=%s costUsd=%s budgetUsd=%s%n",
                reportDirectory, run.metrics().completedRuns(), run.metrics().expectedRuns(),
                run.metrics().structuralSuccessRate(), run.metrics().factFieldAccuracy(),
                run.metrics().deterministicDecisionMatchRate(), budgeted.snapshot().estimatedActualCostUsd(), budgetUsd);
    }

    private static void writeUsdCheckpoint(ObjectMapper mapper, Path directory,
                                           MimoBudgetedModelGateway.BudgetSnapshot snapshot) {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(
                    directory.resolve("mimo-usd-budget.checkpoint.json").toFile(), snapshot);
        } catch (Exception exception) {
            throw new IllegalStateException("cannot write MiMo diagnostic USD checkpoint", exception);
        }
    }
}

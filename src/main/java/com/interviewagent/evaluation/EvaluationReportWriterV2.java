package com.interviewagent.evaluation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.nio.file.*;

public final class EvaluationReportWriterV2 {
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .enable(SerializationFeature.INDENT_OUTPUT);

    public Path startNew(Path reportsRoot, String runId) {
        Path directory = reportsRoot.resolve("v2").resolve(runId);
        try {
            Files.createDirectories(directory.getParent());
            Files.createDirectory(directory);
            return directory;
        } catch (IOException exception) {
            throw new IllegalStateException("cannot create isolated I5 v2 report directory", exception);
        }
    }

    public void writeCheckpoint(Path runDirectory, SingleTurnEvalRunV2 run) {
        try {
            replaceAtomically(runDirectory.resolve("checkpoint.v2.json"), mapper.writeValueAsString(run));
        } catch (IOException exception) {
            throw new IllegalStateException("cannot write I5 v2 checkpoint", exception);
        }
    }

    public void writeBudgetCheckpoint(Path runDirectory, BudgetedModelGateway.BudgetSnapshot budget) {
        try {
            replaceAtomically(runDirectory.resolve("budget.checkpoint.json"),
                    mapper.writeValueAsString(budget));
        } catch (IOException exception) {
            throw new IllegalStateException("cannot write I5 v2 budget checkpoint", exception);
        }
    }

    public void writeFinal(Path runDirectory, SingleTurnEvalRunV2 run) {
        try {
            write(runDirectory.resolve("details.v2.json"), mapper.writeValueAsString(run));
            write(runDirectory.resolve("summary.v2.md"), summary(run));
            write(runDirectory.resolve("semantic-review.v2.template.json"),
                    mapper.writeValueAsString(template(run)));
        } catch (IOException exception) {
            throw new IllegalStateException("cannot write final I5 v2 report", exception);
        }
    }

    private SemanticReviewFileV2 template(SingleTurnEvalRunV2 run) {
        return new SemanticReviewFileV2(
                "2.0", run.runId(), SingleTurnEvalRunV2.ReviewStatus.CODEX_PROPOSED, "",
                run.results().stream().filter(SingleTurnEvalRunV2.CaseResult::structuralSuccess)
                        .map(result -> new SemanticReviewFileV2.Entry(
                                result.caseId(), result.repetition(), false,
                                false, false, "PENDING_REVIEW")).toList());
    }

    private String summary(SingleTurnEvalRunV2 run) {
        SingleTurnEvalRunV2.Metrics metrics = run.metrics();
        return """
                # I5 v2 single-turn evaluation

                - Run: `%s`
                - Execution mode: `%s`
                - Dataset: `%s`
                - Contract/report: `%s` / `%s`
                - Completed: %d / %d
                - Structural success: %s (threshold >= 0.95: %s)
                - Fact-field accuracy: %s (threshold >= 0.80 overall and per field: %s)
                - Fully matched fact runs: %s
                - Deterministic decision match: %s (threshold = 1.00: %s)
                - Hard-rule pass: %s (threshold = 1.00: %s)
                - Relevant and reasonable: %s (threshold >= 0.80: %s)
                - Purpose executed: %s (threshold >= 0.80: %s)
                - Degenerate always-switch: %s
                - Estimated cost: CNY %s / budget CNY %s

                Facts, deterministic decisions, and manual question review are reported separately.
                """.formatted(
                run.runId(), run.executionMode(), run.datasetVersion(), run.contractVersion(), run.reportVersion(),
                metrics.completedRuns(), metrics.expectedRuns(),
                metrics.structuralSuccessRate(), metrics.structuralThresholdPassed(),
                metrics.factFieldAccuracy(), metrics.factThresholdPassed(), metrics.fullyMatchedFactRunRate(),
                metrics.deterministicDecisionMatchRate(), metrics.decisionThresholdPassed(),
                metrics.hardRulePassRate(), metrics.hardRuleThresholdPassed(),
                metrics.relevantAndReasonableRate() == null ? "PENDING" : metrics.relevantAndReasonableRate(),
                metrics.semanticThresholdPassed() == null ? "PENDING" : metrics.semanticThresholdPassed(),
                metrics.purposeExecutedRate() == null ? "PENDING" : metrics.purposeExecutedRate(),
                metrics.purposeThresholdPassed() == null ? "PENDING" : metrics.purposeThresholdPassed(),
                metrics.degenerateAlwaysSwitch(),
                run.budget().estimatedActualCostCny(), run.budget().budgetCny());
    }

    private void write(Path path, String content) throws IOException {
        Files.writeString(path, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private void replaceAtomically(Path path, String content) throws IOException {
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        Files.writeString(temporary, content, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}

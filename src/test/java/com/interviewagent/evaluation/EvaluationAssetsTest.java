package com.interviewagent.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.capability.CapabilityCatalogLoader;
import com.interviewagent.model.contract.JsonContractSchemaValidator;
import com.interviewagent.domain.AnswerEvaluation;
import com.interviewagent.domain.AnswerInterpretability;
import com.interviewagent.domain.ClarificationJudgmentImpact;
import com.interviewagent.domain.DecisionContext;
import com.interviewagent.domain.DecisionPolicy;
import com.interviewagent.domain.EvaluationClarificationNeed;
import com.interviewagent.domain.EvaluationMissingPoint;
import com.interviewagent.domain.FinalActionDecision;
import com.interviewagent.domain.AssessmentMode;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EvaluationAssetsTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private final JsonContractSchemaValidator schemaValidator = new JsonContractSchemaValidator();
    private final EvaluationAssetValidator assetValidator = new EvaluationAssetValidator();

    @Test
    void singleTurnDatasetHasRequiredShapeDistributionAndReferences() throws Exception {
        Path datasetPath = Path.of("eval/single-turn/cases.v1.json");
        JsonNode dataset = mapper.readTree(datasetPath.toFile());
        CapabilityCatalog catalog = new CapabilityCatalogLoader().loadClasspath("/capabilities/java-backend-campus-v1.yaml");

        assertThat(schemaValidator.validate(Path.of("eval/single-turn/single-turn-dataset.schema.json"), datasetPath)).isEmpty();
        assertThat(assetValidator.validateSingleTurnDataset(dataset, catalog)).isEmpty();
        assertThat(dataset.path("datasetStatus").asText()).isEqualTo("FROZEN");
        assertThat(dataset.path("goldenSetFrozenAt").asText()).isNotBlank();
        assertThat(dataset.path("freezeApprovedBy").asText()).isEqualTo("repository-owner");
        assertThat(dataset.path("changeLog")).hasSize(1);
        assertThat(dataset.path("changeLog").get(0).path("affectedCaseIds")).hasSize(25);
    }

    @Test
    void v2FrozenDatasetHasFullStateOrthogonalCoverageAndCannotDegenerateToAlwaysSwitch() throws Exception {
        Path datasetPath = Path.of("eval/single-turn/cases.v2.json");
        JsonNode dataset = mapper.readTree(datasetPath.toFile());
        CapabilityCatalog catalog = new CapabilityCatalogLoader()
                .loadClasspath("/capabilities/java-backend-campus-v1.yaml");

        assertThat(schemaValidator.validate(
                Path.of("eval/single-turn/single-turn-dataset.v2.schema.json"), datasetPath)).isEmpty();
        assertThat(assetValidator.validateSingleTurnDatasetV2(dataset, catalog)).isEmpty();
        assertThat(dataset.path("datasetStatus").asText()).isEqualTo("FROZEN");
        assertThat(dataset.path("goldenSetFrozenAt").isTextual()).isTrue();
        assertThat(dataset.path("freezeApprovedBy").asText()).isEqualTo("repository-owner");
        assertThat(dataset.path("cases")).hasSize(25);
        assertThat(dataset.path("cases").get(0).has("requiredPoints")).isFalse();
        assertThat(dataset.path("cases").get(0).path("assessmentPlan").path("requiredCriteria"))
                .isNotEmpty();
        assertThat(dataset.path("cases").get(0).path("expectedFacts").has("expectedMissingPoints"))
                .isTrue();
        assertThat(dataset.path("cases").get(0).path("assessmentPlan").has("expectedMissingPoints"))
                .isFalse();
        assertThat(dataset.path("cases").findValuesAsText("questionPurpose"))
                .contains("CLARIFY_MEANING", "FILL_REQUIRED_GAP", "ADD_CONSTRAINT",
                        "CHECK_PREREQUISITE", "REFOCUS_TOPIC", "NONE");

        JsonNode st009 = findCase(dataset, "ST2-009");
        JsonNode st021 = findCase(dataset, "ST2-021");
        assertThat(st009.path("state").path("consecutiveOffTopicCount").asInt()).isEqualTo(1);
        assertThat(st009.path("expectedDecision").path("topicDirective").asText())
                .isEqualTo("SWITCH_TOPIC");
        assertThat(st021.path("state").path("followUpCount").asInt()).isZero();
        assertThat(st021.path("expectedDecision").path("questionPurpose").asText())
                .isEqualTo("FILL_REQUIRED_GAP");
    }

    @Test
    void frozenV2FactsDeterministicallyProduceTheirFrozenDecisionLabels() throws Exception {
        SingleTurnEvalDatasetV2 dataset = mapper.findAndRegisterModules().readValue(
                Path.of("eval/single-turn/cases.v2.json").toFile(), SingleTurnEvalDatasetV2.class);
        DecisionPolicy policy = new DecisionPolicy();

        List<String> mismatches = new ArrayList<>();
        for (SingleTurnEvalDatasetV2.Case evalCase : dataset.cases()) {
            SingleTurnEvalDatasetV2.ExpectedFacts facts = evalCase.expectedFacts();
            boolean blocking = facts.clarification()
                    == SingleTurnEvalDatasetV2.ClarificationExpectation.BLOCKING;
            boolean nonBlocking = facts.clarification()
                    == SingleTurnEvalDatasetV2.ClarificationExpectation.NON_BLOCKING;
            AnswerEvaluation evaluation = new AnswerEvaluation(
                    facts.answerStatus(), facts.relevance(), facts.correctness(), facts.completeness(),
                    facts.depth(), facts.confidence(), facts.coverageAssessment(), List.of(),
                    facts.expectedMissingPoints() == SingleTurnEvalDatasetV2.MissingPointExpectation.NONE
                            ? List.of() : List.of(new EvaluationMissingPoint("golden-missing", "golden", 
                            evalCase.capabilityIds().getFirst(), "golden-required")),
                    List.of(), List.of(),
                    blocking ? AnswerInterpretability.AMBIGUOUS : facts.interpretability(), facts.difficultyFit(),
                    blocking || nonBlocking ? List.of(new EvaluationClarificationNeed("golden-clarification", null,
                            "golden", blocking ? ClarificationJudgmentImpact.BLOCKS_EVALUATION
                            : ClarificationJudgmentImpact.NON_BLOCKING)) : List.of());
            SingleTurnEvalDatasetV2.State state = evalCase.state();
            FinalActionDecision actual = policy.decide(new DecisionContext(evalCase.currentDifficulty(),
                    state.followUpCount(), state.totalQuestionCount(), state.unstartedTopicCount(),
                    state.simplifyUsed(), state.consecutiveOffTopicCount(), state.nextTopicId(),
                    state.nextTopicInitialDifficulty()), evaluation, AssessmentMode.FROZEN_PLAN);

            if (actual.topicDirective() != evalCase.expectedDecision().topicDirective()
                    || actual.difficultyDirective() != evalCase.expectedDecision().difficultyDirective()
                    || actual.questionPurpose() != evalCase.expectedDecision().questionPurpose()) {
                mismatches.add(evalCase.caseId() + " expected=" + evalCase.expectedDecision()
                        + " actual=" + actual.topicDirective() + "/" + actual.difficultyDirective()
                        + "/" + actual.questionPurpose());
            }
        }
        assertThat(mismatches).isEmpty();
    }

    @Test
    void threeMultiTurnScriptsAreSchemaValidAndCoverRequiredPaths() throws Exception {
        Path directory = Path.of("eval/multi-turn");
        Path schema = directory.resolve("multi-turn-script.schema.json");
        List<Path> paths;
        try (var stream = Files.list(directory)) {
            paths = stream.filter(path -> path.getFileName().toString().matches("MT-.*\\.json"))
                    .sorted(Comparator.comparing(Path::toString)).toList();
        }
        List<JsonNode> scripts = new ArrayList<>();
        for (Path path : paths) {
            assertThat(schemaValidator.validate(schema, path)).as(path.toString()).isEmpty();
            scripts.add(mapper.readTree(path.toFile()));
        }

        assertThat(assetValidator.validateMultiTurnScripts(scripts)).isEmpty();
    }

    @Test
    void i5ReportAndSemanticReviewSchemasAreValidJsonSchemaDocuments() throws Exception {
        Path runSchema = Path.of("eval/reports/single-turn-run.schema.json");
        Path reviewSchema = Path.of("eval/reports/semantic-review.schema.json");

        assertThat(mapper.readTree(runSchema.toFile()).path("$id").asText())
                .isEqualTo("urn:interview-agent:eval:v1:single-turn-run");
        assertThat(mapper.readTree(reviewSchema.toFile()).path("$id").asText())
                .isEqualTo("urn:interview-agent:eval:v1:semantic-review");
        assertThat(mapper.readTree(Path.of("eval/reports/single-turn-run.v2.schema.json").toFile())
                .path("$id").asText()).isEqualTo("urn:interview-agent:eval:v2:single-turn-run");
        assertThat(mapper.readTree(Path.of("eval/reports/semantic-review.v2.schema.json").toFile())
                .path("$id").asText()).isEqualTo("urn:interview-agent:eval:v2:semantic-review");
    }

    @Test
    void existingMimoReportRemainsValidWithoutNewInvocationFingerprints() throws Exception {
        assertThat(schemaValidator.validate(Path.of("eval/reports/single-turn-run.v2.schema.json"),
                Path.of("eval/reports/v2/i5-mimo-20260812-034247/details.v2.json"))).isEmpty();
    }

    private JsonNode findCase(JsonNode dataset, String caseId) {
        for (JsonNode item : dataset.path("cases")) {
            if (caseId.equals(item.path("caseId").asText())) {
                return item;
            }
        }
        throw new AssertionError("missing case " + caseId);
    }
}

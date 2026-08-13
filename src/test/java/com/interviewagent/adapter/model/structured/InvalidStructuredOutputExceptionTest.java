package com.interviewagent.adapter.model.structured;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InvalidStructuredOutputExceptionTest {
    @Test
    void diagnosticCodeExposesOnlyValidationStages() {
        var failure = new InvalidStructuredOutputException(List.of(
                "evaluation schema: $.missingPoints[0].missingPointId: invalid value secret-value",
                "suggestion schema: $.suggestedAction: unexpected value"));

        assertThat(failure.diagnosticCode()).isEqualTo("EVALUATION_SCHEMA+SUGGESTION_SCHEMA");
        assertThat(failure.diagnosticCode()).doesNotContain("secret-value").doesNotContain("suggestedAction");
    }

    @Test
    void physicalSchemaDiagnosticNamesFieldButNotValue() {
        var failure = new InvalidStructuredOutputException(List.of(
                "physical response schema: $.contractVersion: must be the constant value 1.0-secret"));

        assertThat(failure.diagnosticCode()).isEqualTo("PHYSICAL_CONTRACT_VERSION");
        assertThat(failure.diagnosticCode()).doesNotContain("secret");
    }

    @Test
    void explicitShapeCodeMustBeEnumLikeAndOverridesMessages() {
        var failure = new InvalidStructuredOutputException(
                "MISSING_CONTRACT_VERSION+EXTRA_TOP_LEVEL_FIELD", List.of("contains secret payload"));

        assertThat(failure.diagnosticCode())
                .isEqualTo("MISSING_CONTRACT_VERSION+EXTRA_TOP_LEVEL_FIELD")
                .doesNotContain("secret");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        new InvalidStructuredOutputException("unsafe value", List.of("failure")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void evaluationRuleDiagnosticsDoNotExposeIdentifiersOrQuotes() {
        var failure = new InvalidStructuredOutputException(List.of(
                "answer evidence quote does not match answer text: private-id",
                "unknown suggestion target reference: CAPABILITY:private-capability"));

        assertThat(failure.diagnosticCode()).isEqualTo("EVIDENCE_QUOTE+UNKNOWN_SUGGESTION_TARGET_REF")
                .doesNotContain("private");
    }

    @Test
    void questionRuleDiagnosticsDoNotExposeTextOrReferences() {
        var failure = new InvalidStructuredOutputException(List.of(
                "unknown question focus reference: CAPABILITY:private-capability",
                "question output contains more than one question"));

        assertThat(failure.diagnosticCode()).isEqualTo("QUESTION_FOCUS_REF+QUESTION_MULTIPLE")
                .doesNotContain("private");
    }

    @Test
    void v2EvaluationConsistencyRulesHaveStableSafeDiagnosticCodes() {
        var failure = new InvalidStructuredOutputException(List.of(
                "CLEAR interpretability cannot contain a BLOCKS_EVALUATION clarification need: private-id",
                "missing required point does not reference current-question scope: private-required-point"));

        assertThat(failure.diagnosticCode())
                .isEqualTo("EVAL_CLEAR_BLOCKING+MISSING_REQUIRED_POINT_SCOPE")
                .doesNotContain("private");
    }
}

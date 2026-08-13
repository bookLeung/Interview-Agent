package com.interviewagent.adapter.model.structured;

import java.util.List;
import java.util.LinkedHashSet;

/**
 * Indicates that a model response cannot be accepted as a versioned project contract.
 */
public final class InvalidStructuredOutputException extends RuntimeException {
    private final List<String> validationErrors;
    private final String explicitDiagnosticCode;

    public InvalidStructuredOutputException(List<String> validationErrors) {
        this(null, validationErrors);
    }

    public InvalidStructuredOutputException(String diagnosticCode, List<String> validationErrors) {
        super(String.join("; ", validationErrors));
        if (validationErrors == null || validationErrors.isEmpty()) {
            throw new IllegalArgumentException("validationErrors must not be empty");
        }
        if (diagnosticCode != null && !diagnosticCode.matches("[A-Z0-9_+]+")) {
            throw new IllegalArgumentException("diagnosticCode must contain safe enum-like tokens only");
        }
        this.validationErrors = List.copyOf(validationErrors);
        this.explicitDiagnosticCode = diagnosticCode;
    }

    public List<String> validationErrors() {
        return validationErrors;
    }

    /** Safe stage-level diagnostics: no raw response fragments or candidate content are returned. */
    public String diagnosticCode() {
        if (explicitDiagnosticCode != null) {
            return explicitDiagnosticCode;
        }
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (String error : validationErrors) {
            if (error.contains("answer evidence offsets are out of bounds")) {
                codes.add("EVIDENCE_OFFSET");
            } else if (error.contains("answer evidence quote does not match")) {
                codes.add("EVIDENCE_QUOTE");
            } else if (error.contains("unknown capability reference")) {
                codes.add("UNKNOWN_CAPABILITY_REF");
            } else if (error.contains("missing required point does not reference current-question scope")) {
                codes.add("MISSING_REQUIRED_POINT_SCOPE");
            } else if (error.contains("legacy unplanned evaluation cannot create missing required points")) {
                codes.add("LEGACY_MISSING_REQUIRED_POINT");
            } else if (error.contains("contradiction answer evidence")
                    || error.contains("clarification answer evidence")) {
                codes.add("UNKNOWN_EVIDENCE_REF");
            } else if (error.contains("duplicate answer evidence")) {
                codes.add("DUPLICATE_EVIDENCE_ID");
            } else if (error.contains("duplicate missing point")) {
                codes.add("DUPLICATE_MISSING_POINT_ID");
            } else if (error.contains("duplicate contradiction")) {
                codes.add("DUPLICATE_CONTRADICTION_ID");
            } else if (error.contains("duplicate clarification need")) {
                codes.add("DUPLICATE_CLARIFICATION_ID");
            } else if (error.contains("unknown suggestion target reference")) {
                codes.add("UNKNOWN_SUGGESTION_TARGET_REF");
            } else if (error.contains("suggested difficulty")) {
                codes.add("SUGGESTED_DIFFICULTY_RULE");
            } else if (error.contains("SKIPPED evaluation")) {
                codes.add("SKIPPED_FROM_MODEL");
            } else if (error.contains("CLEAR interpretability cannot contain")) {
                codes.add("EVAL_CLEAR_BLOCKING");
            } else if (error.contains("AMBIGUOUS interpretability requires")) {
                codes.add("EVAL_AMBIGUOUS_NEEDS_CLARIFICATION");
            } else if (error.contains("CONTRADICTORY interpretability requires")) {
                codes.add("EVAL_CONTRADICTORY_NEEDS_CONTRADICTION");
            } else if (error.contains("BLOCKS_EVALUATION requires")) {
                codes.add("EVAL_BLOCKING_FACTS");
            } else if (error.contains("COMPLETE evaluation cannot contain missing")) {
                codes.add("EVAL_COMPLETE_WITH_MISSING");
            } else if (error.contains("non-blocking missing required points require")) {
                codes.add("EVAL_MISSING_REQUIRES_COMPLETENESS");
            } else if (error.contains("OFF_TOPIC answer status requires")) {
                codes.add("EVAL_OFF_TOPIC_RELEVANCE");
            } else if (error.contains("DO_NOT_KNOW is a clear answer shape")) {
                codes.add("EVAL_DO_NOT_KNOW_INTERPRETABILITY");
            } else if (error.contains("complete current-level answer cannot require")) {
                codes.add("EVAL_PREREQUISITE_COMPLETE");
            } else if (error.contains("end-interview decision")) {
                codes.add("QUESTION_AFTER_END");
            } else if (error.contains("question topicId")) {
                codes.add("QUESTION_TOPIC");
            } else if (error.contains("question difficulty")) {
                codes.add("QUESTION_DIFFICULTY");
            } else if (error.contains("SWITCH_TOPIC must produce")) {
                codes.add("QUESTION_SWITCH_SHAPE");
            } else if (error.contains("dynamic question kind/trigger")) {
                codes.add("QUESTION_DYNAMIC_SHAPE");
            } else if (error.contains("unknown question focus reference")) {
                codes.add("QUESTION_FOCUS_REF");
            } else if (error.contains("unknown question source reference")) {
                codes.add("QUESTION_SOURCE_REF");
            } else if (error.contains("question exceeds")) {
                codes.add("QUESTION_LENGTH");
            } else if (error.contains("more than one question")) {
                codes.add("QUESTION_MULTIPLE");
            } else if (error.contains("simplified-Chinese")) {
                codes.add("QUESTION_LANGUAGE");
            } else if (error.contains("forbidden phrase")) {
                codes.add("QUESTION_FORBIDDEN_PHRASE");
            } else if (error.contains("fingerprint")) {
                codes.add("QUESTION_DUPLICATE");
            } else if (error.contains("model response")) {
                codes.add("JSON_RESPONSE");
            } else if (error.startsWith("physical response schema:")) {
                if (error.contains("contractVersion")) {
                    codes.add("PHYSICAL_CONTRACT_VERSION");
                } else if (error.contains("operationId")) {
                    codes.add("PHYSICAL_OPERATION_ID");
                } else if (error.contains("evaluation")) {
                    codes.add("PHYSICAL_EVALUATION");
                } else if (error.contains("suggestion")) {
                    codes.add("PHYSICAL_SUGGESTION");
                } else if (error.toLowerCase(java.util.Locale.ROOT).contains("additional")) {
                    codes.add("PHYSICAL_EXTRA_FIELD");
                } else {
                    codes.add("PHYSICAL_SCHEMA");
                }
            } else if (error.contains("operationId")) {
                codes.add("OPERATION_ID");
            } else if (error.startsWith("evaluation schema:")) {
                codes.add("EVALUATION_SCHEMA");
            } else if (error.startsWith("suggestion schema:")) {
                codes.add("SUGGESTION_SCHEMA");
            } else if (error.startsWith("question schema:")) {
                codes.add("QUESTION_SCHEMA");
            } else if (error.startsWith("evaluation") || error.contains("evidence")
                    || error.contains("missing point") || error.contains("clarification")) {
                codes.add("EVALUATION_RULE");
            } else if (error.startsWith("suggestion") || error.contains("focus ref")
                    || error.contains("suggested difficulty")) {
                codes.add("SUGGESTION_RULE");
            } else if (error.startsWith("question")) {
                codes.add("QUESTION_RULE");
            } else {
                codes.add("CONTRACT_RULE");
            }
        }
        return String.join("+", codes);
    }
}

package com.interviewagent.model.contract.v2;

import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;

import java.util.List;

/**
 * Model-facing v2 answer-evaluation contract. It deliberately contains no action,
 * difficulty-change, topic-transition, or flow-decision output.
 */
public final class EvaluationContract {
    private EvaluationContract() {
    }

    public record Input(
            TopicContext currentTopic,
            QuestionContext currentQuestion,
            AnswerContext answer,
            List<PriorTurn> priorTurns,
            List<EvidenceContext> relevantResumeEvidence,
            List<CapabilityContext> capabilityNodes,
            List<RequiredPointContext> requiredPoints,
            List<OptionalDepthPointContext> optionalDepthPoints,
            AssessmentMode assessmentMode,
            int followUpCount,
            boolean simplifyUsed
    ) {
    }

    public record TopicContext(String topicId, String objective, Difficulty difficulty,
                               List<String> capabilityIds) {
    }

    public record QuestionContext(String questionId, String questionText, QuestionKind questionKind,
                                  QuestionTrigger trigger, List<ContractRef> focusRefs,
                                  List<String> requiredPointRefs) {
    }

    public record AnswerContext(String answerId, AnswerStatus submissionStatus, String answerText) {
    }

    public record PriorTurn(String questionId, String questionSummary, String answerId, String answerSummary,
                            String evaluationSummary) {
    }

    public record EvidenceContext(String evidenceId, String quote) {
    }

    public record CapabilityContext(String capabilityId, String name, String description) {
    }

    public record RequiredPointContext(String requiredPointId, String description, String capabilityId) {
    }

    public record OptionalDepthPointContext(String optionalPointId, String description, String capabilityId) {
    }

    public record EvaluationFacts(
            AnswerStatus answerStatus,
            Relevance relevance,
            Correctness correctness,
            Completeness completeness,
            AnswerDepth depth,
            EvaluationConfidence confidence,
            AnswerInterpretability interpretability,
            List<AnswerEvidence> evidence,
            List<MissingRequiredPoint> missingRequiredPoints,
            List<Contradiction> contradictions,
            List<ClarificationNeed> clarificationNeeds,
            DifficultyFit difficultyFit,
            CoverageAssessment coverageAssessment
    ) {
    }

    public record AnswerEvidence(String evidenceId, String quote, int startOffset, int endOffset,
                                 List<SupportedField> supports) {
    }

    public enum SupportedField {
        ANSWER_STATUS,
        RELEVANCE,
        CORRECTNESS,
        COMPLETENESS,
        DEPTH,
        INTERPRETABILITY,
        DIFFICULTY_FIT,
        COVERAGE_ASSESSMENT
    }

    public record MissingRequiredPoint(String missingPointId, String description,
                                       String requirementRef, String capabilityRef) {
    }

    public record Contradiction(String contradictionId, List<String> answerEvidenceRefs, String description) {
    }

    public record ClarificationNeed(String clarificationNeedId, String evidenceRef,
                                    String unresolvedMeaning, ClarificationJudgmentImpact judgmentImpact) {
    }
}

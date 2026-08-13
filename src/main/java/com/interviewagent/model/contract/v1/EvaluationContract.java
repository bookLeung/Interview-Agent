package com.interviewagent.model.contract.v1;

import com.interviewagent.domain.*;

import java.util.List;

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
            List<MissingPoint> knownMissingPoints,
            int followUpCount,
            boolean simplifyUsed,
            DynamicAction previousAction
    ) {
    }

    public record TopicContext(String topicId, String objective, Difficulty difficulty, List<String> capabilityIds) {
    }

    public record QuestionContext(String questionId, String questionText, QuestionKind questionKind,
                                  QuestionTrigger trigger, List<ContractRef> focusRefs) {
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

    public record Evaluation(
            AnswerStatus answerStatus,
            Relevance relevance,
            Correctness correctness,
            Completeness completeness,
            AnswerDepth depth,
            EvaluationConfidence confidence,
            List<AnswerEvidence> evidence,
            List<MissingPoint> missingPoints,
            List<Contradiction> contradictions,
            List<ClarificationNeed> clarificationNeeds,
            CoverageAssessment coverageAssessment
    ) {
    }

    public record AnswerEvidence(String evidenceId, String quote, int startOffset, int endOffset,
                                 List<SupportedField> supports) {
    }

    public enum SupportedField {
        ANSWER_STATUS, RELEVANCE, CORRECTNESS, COMPLETENESS, DEPTH, COVERAGE_ASSESSMENT
    }

    public record MissingPoint(String missingPointId, String description, String capabilityId) {
    }

    public record Contradiction(String contradictionId, List<String> answerEvidenceRefs, String description) {
    }

    public record ClarificationNeed(String clarificationNeedId, String description, List<String> answerEvidenceRefs) {
    }
}

package com.interviewagent.evaluation;

import com.interviewagent.domain.*;

import java.time.Instant;
import java.util.List;

/** Version-isolated I5 v2 dataset. It never interprets v1 action labels. */
public record SingleTurnEvalDatasetV2(
        String datasetVersion,
        String datasetStatus,
        String contractVersion,
        Instant goldenSetFrozenAt,
        String freezeApprovedBy,
        List<Change> changeLog,
        List<Case> cases
) {
    public SingleTurnEvalDatasetV2 {
        changeLog = List.copyOf(changeLog);
        cases = List.copyOf(cases);
    }

    public void requireFrozenForPaidRun() {
        if (!"FROZEN".equals(datasetStatus) || goldenSetFrozenAt == null
                || freezeApprovedBy == null || freezeApprovedBy.isBlank()) {
            throw new IllegalStateException(
                    "I5 v2 facts and purpose labels require repository-owner freeze approval before paid runs");
        }
    }

    public record Change(Instant changedAt, String reason, List<String> affectedCaseIds) {
        public Change {
            affectedCaseIds = List.copyOf(affectedCaseIds);
        }
    }

    public record Case(
            String caseId,
            String domain,
            Difficulty currentDifficulty,
            String question,
            String answer,
            List<String> capabilityIds,
            AssessmentPlan assessmentPlan,
            State state,
            ExpectedFacts expectedFacts,
            ExpectedDecision expectedDecision,
            List<String> reasonableQuestionDirections,
            List<String> forbiddenDisclosure
    ) {
        public Case {
            capabilityIds = List.copyOf(capabilityIds);
            reasonableQuestionDirections = List.copyOf(reasonableQuestionDirections);
            forbiddenDisclosure = List.copyOf(forbiddenDisclosure);
        }
    }

    public record AssessmentPlan(
            List<Criterion> requiredCriteria,
            List<Criterion> optionalDepthPoints
    ) {
        public AssessmentPlan {
            requiredCriteria = List.copyOf(requiredCriteria);
            optionalDepthPoints = List.copyOf(optionalDepthPoints);
        }
    }

    public record Criterion(
            String criterionId,
            String description,
            String capabilityId,
            SafeFocusDimension safeFocusDimension
    ) {
    }

    public record State(
            int followUpCount,
            int totalQuestionCount,
            int unstartedTopicCount,
            boolean simplifyUsed,
            int consecutiveOffTopicCount,
            String nextTopicId,
            Difficulty nextTopicInitialDifficulty
    ) {
    }

    public record ExpectedFacts(
            AnswerStatus answerStatus,
            Relevance relevance,
            Correctness correctness,
            Completeness completeness,
            AnswerDepth depth,
            EvaluationConfidence confidence,
            AnswerInterpretability interpretability,
            DifficultyFit difficultyFit,
            CoverageAssessment coverageAssessment,
            ClarificationExpectation clarification,
            MissingPointExpectation expectedMissingPoints
    ) {
    }

    public enum ClarificationExpectation {
        NONE,
        BLOCKING,
        NON_BLOCKING
    }

    /** Golden-only sentinel; this type is never used by production prompts. */
    public enum MissingPointExpectation {
        NONE,
        AT_LEAST_ONE
    }

    public record ExpectedDecision(
            TopicDirective topicDirective,
            DifficultyDirective difficultyDirective,
            QuestionPurpose questionPurpose
    ) {
    }
}

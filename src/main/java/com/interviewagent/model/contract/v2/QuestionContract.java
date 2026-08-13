package com.interviewagent.model.contract.v2;

import com.interviewagent.audit.ReasonCode;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;

import java.util.List;

/**
 * Question generation consumes the three system-decided dimensions directly.
 * Legacy action/trigger values are compatibility output only.
 */
public final class QuestionContract {
    private QuestionContract() {
    }

    public record Input(
            TopicDirective topicDirective,
            DifficultyDirective difficultyDirective,
            QuestionPurpose questionPurpose,
            Difficulty difficultyBefore,
            Difficulty difficultyAfter,
            ReasonCode reasonCode,
            boolean closeCurrentTopic,
            boolean endInterview,
            SafeFocusDimension safeFocusDimension,
            String candidateVisibleCurrentQuestion,
            List<String> alreadyPresentedQuestions,
            OutputPolicy outputPolicy,
            DynamicAction legacyAction
    ) {
    }

    public record OutputPolicy(String language, int maxLength, boolean singleQuestion,
                               List<String> forbiddenPhrases) {
    }

    public record GeneratedQuestion(
            String questionText,
            QuestionKind questionKind,
            QuestionTrigger trigger,
            Difficulty difficulty,
            AssessmentPlanDraft assessmentPlan,
            List<ContractWarningCode> generationWarnings
    ) {
    }

    public record AssessmentPlanDraft(
            List<CriterionDraft> requiredCriteria,
            List<CriterionDraft> optionalDepthPoints
    ) {
    }

    public record CriterionDraft(String description, SafeFocusDimension safeFocusDimension) {
    }
}

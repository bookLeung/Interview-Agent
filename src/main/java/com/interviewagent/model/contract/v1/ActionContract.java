package com.interviewagent.model.contract.v1;

import com.interviewagent.audit.ReasonCode;
import com.interviewagent.domain.Difficulty;
import com.interviewagent.domain.DynamicAction;

import java.util.List;

public final class ActionContract {
    private ActionContract() {
    }

    public record Input(
            EvaluationContract.Evaluation evaluation,
            String topicId,
            Difficulty currentDifficulty,
            int followUpCount,
            int totalQuestionCount,
            int remainingTopicCount,
            int remainingQuestionBudget,
            boolean simplifyUsed,
            int consecutiveOffTopicCount,
            List<DynamicAction> actionVocabulary
    ) {
    }

    public record Suggestion(DynamicAction suggestedAction, List<ContractRef> targetFocusRefs,
                             String shortRationale, Difficulty suggestedDifficulty) {
    }

    public record FinalDecision(
            DynamicAction suggestedAction,
            DynamicAction finalAction,
            List<DynamicAction> allowedActionsAtDecision,
            ReasonCode overrideReasonCode,
            Difficulty difficultyBefore,
            Difficulty difficultyAfter,
            boolean closeCurrentTopic,
            boolean endInterview,
            String nextTopicId,
            List<ContractRef> targetFocusRefs,
            String shortDecisionBasis
    ) {
    }

    public record EvaluationAndSuggestion(EvaluationContract.Evaluation evaluation, Suggestion suggestion) {
    }
}

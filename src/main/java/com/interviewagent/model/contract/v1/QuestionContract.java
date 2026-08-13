package com.interviewagent.model.contract.v1;

import com.interviewagent.domain.ContractWarningCode;
import com.interviewagent.domain.Difficulty;
import com.interviewagent.domain.QuestionKind;
import com.interviewagent.domain.QuestionTrigger;

import java.util.List;

public final class QuestionContract {
    private QuestionContract() {
    }

    public record Input(
            ActionContract.FinalDecision finalDecision,
            TopicContext topic,
            List<ContractRef> latestFocusRefs,
            List<String> priorQuestionSummaries,
            List<String> interviewQuestionFingerprints,
            OutputPolicy outputPolicy
    ) {
    }

    public record TopicContext(String topicId, String objective, List<ContractRef> sourceRefs,
                               Difficulty difficulty) {
    }

    public record OutputPolicy(String language, int maxLength, boolean singleQuestion,
                               List<String> forbiddenPhrases) {
    }

    public record GeneratedQuestion(
            String questionText,
            QuestionKind questionKind,
            QuestionTrigger trigger,
            String topicId,
            Difficulty difficulty,
            List<ContractRef> focusRefs,
            List<ContractRef> sourceRefs,
            List<ContractWarningCode> generationWarnings
    ) {
    }
}

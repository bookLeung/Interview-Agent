package com.interviewagent.adapter.scripted;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.domain.ProducerRole;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ActionContract;
import com.interviewagent.model.contract.v1.ContractEnvelope;
import com.interviewagent.model.contract.v1.EvaluationContract;
import com.interviewagent.model.contract.v1.QuestionContract;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScriptedAdaptersTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void scriptedAdaptersReturnOnlyQueuedOutputsAndFailWhenExhausted() throws Exception {
        EvaluationContract.Evaluation evaluation = readResult(
                "fixtures/mock-model/answer-evaluation.partial.v1.json", EvaluationContract.Evaluation.class);
        ActionContract.Suggestion suggestion = readResult(
                "fixtures/mock-model/action-suggestion.follow-up.v1.json", ActionContract.Suggestion.class);
        QuestionContract.GeneratedQuestion question = readResult(
                "fixtures/mock-model/generated-question.follow-up.v1.json", QuestionContract.GeneratedQuestion.class);
        ContractEnvelope<ActionContract.EvaluationAndSuggestion> evaluationEnvelope = new ContractEnvelope<>(
                "1.0", "op-script-eval", List.of(), ProducerRole.ANSWER_EVALUATOR,
                new ActionContract.EvaluationAndSuggestion(evaluation, suggestion), List.of());
        ContractEnvelope<QuestionContract.GeneratedQuestion> questionEnvelope = new ContractEnvelope<>(
                "1.0", "op-script-question", List.of(), ProducerRole.QUESTION_GENERATOR, question, List.of());
        ScriptedEvaluationAndSuggestionProvider evaluationProvider =
                new ScriptedEvaluationAndSuggestionProvider(List.of(evaluationEnvelope));
        ScriptedQuestionGenerator questionGenerator = new ScriptedQuestionGenerator(List.of(questionEnvelope));

        assertThat(evaluationProvider.evaluateAndSuggest(null)).isSameAs(evaluationEnvelope);
        assertThat(questionGenerator.generate(null)).isSameAs(questionEnvelope);
        assertThat(evaluationProvider.remainingOutputs()).isZero();
        assertThat(questionGenerator.remainingOutputs()).isZero();
        assertThatThrownBy(() -> evaluationProvider.evaluateAndSuggest(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("exhausted");
        assertThatThrownBy(() -> questionGenerator.generate(null))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("exhausted");
    }

    @Test
    void v2ScriptedAdaptersExposeFactsAndQuestionsWithoutAnActionSuggestion() {
        com.interviewagent.model.contract.v2.EvaluationContract.EvaluationFacts facts =
                new com.interviewagent.model.contract.v2.EvaluationContract.EvaluationFacts(
                        AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.MOSTLY_CORRECT,
                        Completeness.PARTIAL, AnswerDepth.SHALLOW, EvaluationConfidence.HIGH,
                        AnswerInterpretability.CLEAR, List.of(), List.of(), List.of(), List.of(),
                        DifficultyFit.AT_LEVEL, CoverageAssessment.INSUFFICIENT);
        com.interviewagent.model.contract.v2.QuestionContract.GeneratedQuestion question =
                new com.interviewagent.model.contract.v2.QuestionContract.GeneratedQuestion(
                        "请补充失败处理方式？", QuestionKind.DYNAMIC_FOLLOW_UP,
                        QuestionTrigger.FOLLOW_UP, Difficulty.INTERMEDIATE,
                        new com.interviewagent.model.contract.v2.QuestionContract.AssessmentPlanDraft(
                                List.of(new com.interviewagent.model.contract.v2.QuestionContract.CriterionDraft(
                                        "说明失败处理",
                                        com.interviewagent.domain.SafeFocusDimension.RECOVERY)), List.of()),
                        List.of());
        ScriptedAnswerEvaluationProvider evaluator =
                new ScriptedAnswerEvaluationProvider(List.of(facts));
        ScriptedQuestionGeneratorV2 generator =
                new ScriptedQuestionGeneratorV2(List.of(question));

        assertThat(evaluator.evaluate(null)).isSameAs(facts);
        assertThat(generator.generate(null)).isSameAs(question);
        assertThat(evaluator.remainingOutputs()).isZero();
        assertThat(generator.remainingOutputs()).isZero();
    }

    private <T> T readResult(String path, Class<T> type) throws Exception {
        JsonNode result = mapper.readTree(Path.of(path).toFile()).path("result");
        return mapper.treeToValue(result, type);
    }
}

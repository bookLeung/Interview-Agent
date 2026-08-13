package com.interviewagent.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.domain.DynamicAction;
import com.interviewagent.domain.InterviewPlanDefinition;
import com.interviewagent.domain.InterviewQuestion;
import com.interviewagent.model.contract.v1.ActionContract;
import com.interviewagent.model.contract.v1.EvaluationContract;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.QuestionContract;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class InterviewContractMapperTest {
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final InterviewContractMapper mapper = new InterviewContractMapper();

    @Test
    void mapsFrozenPlanAndScriptedOutputsWithoutProviderTypesEnteringDomain() throws Exception {
        PlanContract.InterviewPlan planContract = readResult(
                "fixtures/plans/five-topic-plan.v1.json", PlanContract.InterviewPlan.class);
        EvaluationContract.Evaluation evaluationContract = readResult(
                "fixtures/mock-model/answer-evaluation.partial.v1.json", EvaluationContract.Evaluation.class);
        ActionContract.Suggestion suggestionContract = readResult(
                "fixtures/mock-model/action-suggestion.follow-up.v1.json", ActionContract.Suggestion.class);
        QuestionContract.GeneratedQuestion questionContract = readResult(
                "fixtures/mock-model/generated-question.follow-up.v1.json", QuestionContract.GeneratedQuestion.class);

        InterviewPlanDefinition plan = mapper.toDomain(planContract);
        var evaluation = mapper.toDomain(evaluationContract);
        var suggestion = mapper.toDomain(suggestionContract);
        InterviewQuestion question = mapper.toDomain("question-mapped-001", questionContract);

        assertThat(plan.topics()).hasSize(5);
        assertThat(evaluation.missingPoints()).extracting(item -> item.missingPointId())
                .containsExactly("missing-001");
        assertThat(suggestion.suggestedAction()).isEqualTo(DynamicAction.FOLLOW_UP);
        assertThat(question.questionId()).isEqualTo("question-mapped-001");
        assertThat(question.topicId()).isEqualTo("topic-001");
    }

    private <T> T readResult(String path, Class<T> type) throws Exception {
        JsonNode result = objectMapper.readTree(Path.of(path).toFile()).path("result");
        return objectMapper.treeToValue(result, type);
    }
}

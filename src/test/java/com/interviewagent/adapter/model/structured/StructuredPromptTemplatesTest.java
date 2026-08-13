package com.interviewagent.adapter.model.structured;

import com.interviewagent.audit.ReasonCode;
import com.interviewagent.domain.*;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v2.EvaluationContract;
import com.interviewagent.model.contract.v2.QuestionContract;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StructuredPromptTemplatesTest {
    private final StructuredPromptTemplates templates = new StructuredPromptTemplates();

    @Test
    void evaluationPromptPinsJsonContractAndDoesNotAskForHiddenReasoning() {
        EvaluationContract.Input input = new EvaluationContract.Input(
                new EvaluationContract.TopicContext("topic-001", "缓存一致性", Difficulty.INTERMEDIATE,
                        List.of("data.redis.cache")),
                new EvaluationContract.QuestionContext("question-001", "如何处理缓存一致性？",
                        QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START,
                        List.of(ref(ContractRef.RefType.CAPABILITY, "data.redis.cache")),
                        List.of("required-001")),
                new EvaluationContract.AnswerContext("answer-001", AnswerStatus.NORMAL, "先更新数据库"),
                List.of(), List.of(),
                List.of(new EvaluationContract.CapabilityContext(
                        "data.redis.cache", "缓存", "缓存一致性")),
                List.of(new EvaluationContract.RequiredPointContext(
                        "required-001", "说明失败处理", "data.redis.cache")),
                List.of(new EvaluationContract.OptionalDepthPointContext(
                        "optional-001", "讨论极端并发", "data.redis.cache")),
                AssessmentMode.FROZEN_PLAN,
                0, false
        );

        var prompt = templates.evaluation("op-turn-001", input);

        assertThat(prompt.promptVersion()).isEqualTo("answer-evaluation-frozen-plan-v3");
        assertThat(prompt.userPrompt()).contains("顶层必须恰好只有")
                .contains("禁止输出 suggestion、suggestedAction、finalAction")
                .contains("\"contractVersion\":\"2.0\"")
                .contains("逐字复制 answerContext.answerText", "返回空 evidence 数组")
                .contains("startOffset=0、endOffset=6")
                .contains("BLOCKS_EVALUATION", "missingRequiredPoints", "difficultyFit")
                .contains("只按 currentQuestion.requiredPointRefs", "optionalDepthPoints", "LEGACY_UNPLANNED")
                .contains("SUFFICIENT 是积极结论", "新约束维度", "不是动作建议")
                .contains("correctness=UNKNOWN", "completeness=UNKNOWN", "NEEDS_PREREQUISITE_CHECK")
                .doesNotContain("expectedMissingPoints");
        assertThat(prompt.systemPrompt()).contains("JSON", "隐藏思考过程");
        assertThat(prompt.userPrompt())
                .contains("op-turn-001", "AnswerEvaluationFacts", "interpretability", "coverageAssessment")
                .doesNotContain("```json");
    }

    @Test
    void questionPromptContainsFinalDecisionAndExactEnvelopeSchema() {
        ContractRef topic = ref(ContractRef.RefType.TOPIC, "topic-002");
        QuestionContract.Input input = new QuestionContract.Input(
                TopicDirective.SWITCH_TOPIC, DifficultyDirective.FROM_NEXT_TOPIC_PLAN,
                QuestionPurpose.NONE, Difficulty.INTERMEDIATE, Difficulty.BASIC,
                ReasonCode.TOPIC_COVERAGE_SUFFICIENT, true, false, null,
                "请说明你刚才提到的实现思路？", List.of("请介绍项目背景？"),
                new QuestionContract.OutputPolicy("ZH-CN", 300, true, List.of("正确答案")),
                DynamicAction.SWITCH_TOPIC
        );

        var prompt = templates.question("op-question-003", List.of(), input);

        assertThat(prompt.promptVersion()).isEqualTo("question-current-question-generation-v7");
        assertThat(prompt.userPrompt())
                .contains("op-question-003", "QUESTION_GENERATOR", "$defs.question", "topicDirective")
                .contains("只问一个", "不得重新选择主题、难度或提问目的", "顶层必须恰好只有")
                .contains("CLARIFY_MEANING", "FILL_REQUIRED_GAP", "CHECK_PREREQUISITE")
                .contains("assessmentPlan", "candidateVisibleCurrentQuestion", "safeFocusDimension")
                .doesNotContain("topic-002", "Java 基础")
                .contains("禁止输出 contractVersion、operationId、inputRefs、producerRole、result、warnings")
                .contains("必须只含一个问号", "末尾的全角“？”");
        assertThat(questionInputJson(prompt.userPrompt())).doesNotContain("CAPABILITY");
    }

    private static ContractRef ref(ContractRef.RefType type, String id) {
        return new ContractRef(type, id, null);
    }

    private static String questionInputJson(String prompt) {
        String startMarker = "QuestionGenerationInput JSON：\n";
        String endMarker = "\n\nQuestionGenerationInput v2 Schema：";
        int start = prompt.indexOf(startMarker) + startMarker.length();
        return prompt.substring(start, prompt.indexOf(endMarker, start));
    }
}


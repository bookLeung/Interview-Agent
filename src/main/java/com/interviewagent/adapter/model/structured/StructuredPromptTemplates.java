package com.interviewagent.adapter.model.structured;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.capability.CapabilityCatalog;
import com.interviewagent.model.contract.v1.ContractRef;
import com.interviewagent.model.contract.v1.PlanContract;
import com.interviewagent.model.contract.v1.ResumeContract;
import com.interviewagent.model.contract.v2.EvaluationContract;
import com.interviewagent.model.contract.v2.QuestionContract;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Versioned prompt templates for the two I3 structured model operations.
 * Prompts are values passed to the gateway and must never be written to normal runtime logs.
 */
public final class StructuredPromptTemplates {
    public static final String RESUME_PROMPT_VERSION = "resume-parse-v1";
    public static final String PLAN_PROMPT_VERSION = "interview-plan-v1";
    public static final String EVALUATION_PROMPT_VERSION = "answer-evaluation-frozen-plan-v3";
    public static final String QUESTION_PROMPT_VERSION = "question-current-question-generation-v7";

    private static final String SYSTEM_PROMPT = """
            你是 Java 后端校招技术面试的结构化处理组件。只依据输入提供的信息工作，不补造事实。
            你的响应必须是单个 JSON 对象，禁止 Markdown 代码块、解释、点评、答案提示和隐藏思考过程。
            严格遵守给定 JSON Schema：不增加字段，不使用未知枚举，不生成数据库 ID、状态版本或最终动作。
            """.strip();

    private final ObjectMapper mapper;
    private final String resumeSchema;
    private final String planSchema;
    private final String evaluationInputSchema;
    private final String evaluationResponseSchema;
    private final String evaluationSchema;
    private final String questionInputSchema;
    private final String questionSchema;

    /** Loads the frozen v1 schemas from the application classpath. */
    public StructuredPromptTemplates() {
        this(new ObjectMapper(), null);
    }

    public StructuredPromptTemplates(Path contractDirectory) {
        this(new ObjectMapper(), contractDirectory);
    }

    StructuredPromptTemplates(ObjectMapper mapper, Path contractDirectory) {
        this.mapper = mapper.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
        try {
            resumeSchema = read(contractDirectory, "v1", "resume-profile.schema.json");
            planSchema = read(contractDirectory, "v1", "interview-plan.schema.json");
            evaluationInputSchema = read(contractDirectory, "v2", "answer-evaluation-input.schema.json");
            evaluationResponseSchema = read(contractDirectory, "v2", "evaluation-response.schema.json");
            evaluationSchema = read(contractDirectory, "v2", "answer-evaluation.schema.json");
            questionInputSchema = read(contractDirectory, "v2", "question-generation-input.schema.json");
            questionSchema = read(contractDirectory, "v2", "generated-question.schema.json");
        } catch (IOException exception) {
            throw new IllegalArgumentException("cannot load structured contract schemas", exception);
        }
    }

    /**
     * The parser receives only the sanitized resume input and capability catalog. A JD is deliberately absent from
     * both this API and its prompt so that JD content cannot be promoted into candidate experience.
     */
    public StructuredPrompt resume(String operationId, ResumeContract.Input input,
                                   CapabilityCatalog capabilityCatalog,
                                   String profileId, int profileVersion) {
        return new StructuredPrompt(
                RESUME_PROMPT_VERSION,
                SYSTEM_PROMPT,
                """
                        解析脱敏简历为 ResumeProfile。你不会收到岗位 JD，禁止补造简历原文中不存在的经历、职责或成果。
                        所有经历、技术、职责、成果和追问点必须引用 sanitizedResumeText 中可精确定位的 sourceEvidence。
                        capabilityId 只能来自提供的能力树；技术关键词不代表候选人达到高级水平。
                        profileId 和 profileVersion 已由应用分配，必须原样回显为：%s / %d。

                        只返回一个 JSON 对象，且恰好包含 result 与 warnings 两个字段：
                        {"result": <ResumeProfile result>, "warnings": <有限枚举数组>}
                        operationId、inputRefs、producerRole 和 contractVersion 由应用包装，禁止输出这些字段。

                        ResumeParseInput JSON：
                        %s

                        完整 Java 后端能力树 JSON：
                        %s

                        ResumeProfile 信封 Schema（result 使用其中 $defs.profile）：
                        %s
                        """.formatted(profileId, profileVersion, versionedInputJson(operationId, input),
                        jsonIncludingNulls(capabilityCatalog), resumeSchema).strip()
        );
    }

    /** The planner receives the already validated profile and complete catalog nodes, not merely their IDs. */
    public StructuredPrompt plan(String operationId, PlanContract.Input input,
                                 ResumeContract.Profile validatedProfile,
                                 CapabilityCatalog capabilityCatalog,
                                 String planId, int planVersion, List<String> topicIds) {
        return new StructuredPrompt(
                PLAN_PROMPT_VERSION,
                SYSTEM_PROMPT,
                """
                        根据已验证 ResumeProfile、可选脱敏 JD、完整能力树和固定 planningPolicy 生成恰好 5 个主题。
                        经历优先且不得复制或虚构经历；经历不足时按经历关联基础知识、独立基础主题的顺序回填。
                        JD 只能在能力树范围内影响最多一个低优先级主题，不能成为候选人经历来源或增加主题数。
                        经历主题必须从 INTERMEDIATE 开始，能力和来源引用必须来自以下输入。

                        planId 和 planVersion 已由应用分配，必须原样回显为：%s / %d。
                        order 1..5 的 topicId 已由应用依次分配，必须原样回显：%s。

                        只返回一个 JSON 对象，且恰好包含 result 与 warnings 两个字段：
                        {"result": <InterviewPlan result>, "warnings": <有限枚举数组>}
                        operationId、inputRefs、producerRole 和 contractVersion 由应用包装，禁止输出这些字段。

                        PlanGenerationInput JSON：
                        %s

                        已验证 ResumeProfile JSON：
                        %s

                        完整 Java 后端能力树 JSON：
                        %s

                        InterviewPlan 信封 Schema（result 使用其中 $defs.plan）：
                        %s
                        """.formatted(planId, planVersion, json(topicIds), versionedInputJson(operationId, input),
                        jsonIncludingNulls(validatedProfile), jsonIncludingNulls(capabilityCatalog), planSchema).strip()
        );
    }

    public StructuredPrompt evaluation(String operationId, EvaluationContract.Input input) {
        return new StructuredPrompt(
                EVALUATION_PROMPT_VERSION,
                SYSTEM_PROMPT,
                """
                        只执行候选人回答的事实评价，不选择下一步动作、主题、难度变化或流程。operationId 必须原样使用：%s
                        evaluation 必须符合 AnswerEvaluationFacts 的 result 定义。
                        SKIPPED 由应用构造，禁止在模型输出中使用。
                        顶层必须恰好只有 contractVersion、operationId、evaluation 三个字段。
                        contractVersion 必须是字符串 "2.0"。
                        禁止输出 suggestion、suggestedAction、finalAction、legacyAction、suggestedDifficulty、
                        topicDirective、difficultyDirective、questionPurpose、allowedActionsAtDecision、
                        result、warnings、inputRefs、producerRole 或任何流程建议。
                        严格使用以下物理骨架，不得添加其他顶层字段：
                        {"contractVersion":"2.0","operationId":"%s","evaluation":{...}}

                        评价边界：
                        1. completeness 和 missingRequiredPoints 只按 currentQuestion.requiredPointRefs 对应的当前问题必要范围判断。
                           “还能问更深”不等于原回答不完整；原题之外的新场景、权衡或实现细节不得伪造成缺失点。
                           optionalDepthPoints 只帮助判断深度；缺失 optionalDepthPoints 绝不能降低 completeness，
                           也绝不能生成 missingRequiredPoints。
                           assessmentMode=LEGACY_UNPLANNED 时 requiredPoints 必须为空，且禁止生成 missingRequiredPoints。
                        2. interpretability 判断候选人的现有主张能否被可靠地唯一解释。
                           只有不补充新知识、仅说明原话就会改变正确性或完整性判断时，才生成
                           judgmentImpact=BLOCKS_EVALUATION 的 clarificationNeed。
                        3. “我不知道”、明确错误、记不清某个知识点、清楚地偏题都不是表达歧义。
                           非阻塞的泛化措辞使用 NON_BLOCKING，不得阻止对已清楚内容的评价。
                        4. 每个 missingRequiredPoint.requirementRef 必须来自 currentQuestion.requiredPointRefs；
                           capabilityRef 为空或来自 capabilityNodes。description 只简述缺口，不写完整标准答案。
                        5. difficultyFit=AT_LEVEL 表示在当前难度仍可有效评价或补充；
                           仅当回答表明需要先检查更低一级前置概念时使用 NEEDS_PREREQUISITE_CHECK；
                           信息不足以判断时使用 UNKNOWN。浅或不完整本身不自动等于需要降级。
                        6. coverageAssessment 评价当前主题是否已考察充分。SUFFICIENT 是积极结论：只有当前回答
                           已让当前题必要范围得到可靠评价，且从 optionalDepthPoints 中看不到仍未考察、可安全加入的
                           新场景、故障、边界或权衡时才使用。回答“看起来合理”、只覆盖部分机制、或仅仅没有
                           missingRequiredPoints，都不足以输出 SUFFICIENT。
                           不得因为理论上总能无限深挖而永远输出 INSUFFICIENT；但当必要范围已完整、正确且有
                           预期深度，而 optionalDepthPoints 仍指向一个尚未触及的新约束维度时，输出
                           completeness=COMPLETE、coverageAssessment=INSUFFICIENT，不生成 missingRequiredPoints。
                        7. 以下是字段边界示例，不是动作建议，也不是额外事实来源：
                           - 当前题必要点有明确遗漏：保留相应 missingRequiredPoints，coverageAssessment=INSUFFICIENT；
                             不得把原题之外的新场景或权衡伪造成必要遗漏。
                           - 当前题必要点已完整、回答正确且有预期深度，但还能安全考察一个未触及的新约束维度：
                             completeness=COMPLETE、coverageAssessment=INSUFFICIENT，missingRequiredPoints 为空。
                           - 被问对象、范围、指标、责任归属或因果含义含糊，且不同解释会改变正确性或完整性判断：
                             生成 BLOCKS_EVALUATION clarificationNeed，并同时令 correctness=UNKNOWN、
                             completeness=UNKNOWN。只缺少细节或可在不改变判断下理解的泛化措辞不是阻塞歧义。
                           - 只有先核实更低一级概念才能有效评价当前回答时才使用
                             difficultyFit=NEEDS_PREREQUISITE_CHECK；浅、简短或不完整回答本身不是前置知识缺失。

                        evidence.quote 必须逐字复制 answerContext.answerText 的连续子串；startOffset/endOffset 使用 Java UTF-16 下标且满足左闭右开。
                        如果不能保证 quote 和偏移完全匹配，返回空 evidence 数组，禁止生成近似 quote 或猜测偏移。
                        本次 answerContext.answerText 的 Java UTF-16 长度是 %d。若长度不超过 240 且需要证据，优先逐字引用完整回答，并使用 startOffset=0、endOffset=%d。

                        AnswerEvaluationInput v2 JSON：
                        %s

                        AnswerEvaluationInput v2 Schema：
                        %s

                        物理响应 Schema：
                        %s

                        AnswerEvaluationFacts 逻辑 Schema（使用其中 $defs.evaluation）：
                        %s
                        """.formatted(operationId, operationId, input.answer().answerText().length(),
                        input.answer().answerText().length(), versionedInputJson(operationId, "2.0", input),
                        evaluationInputSchema, evaluationResponseSchema, evaluationSchema).strip()
        );
    }

    public StructuredPrompt question(String operationId, List<ContractRef> inputRefs, QuestionContract.Input input) {
        return new StructuredPrompt(
                QUESTION_PROMPT_VERSION,
                SYSTEM_PROMPT,
                """
                        根据系统已经确定的 topicDirective、difficultyDirective、questionPurpose 和 safeFocusDimension
                        生成恰好一个简体中文面试问题。它们是真源，不得重新选择主题、难度或提问目的。
                        candidateVisibleCurrentQuestion 是候选人已经看到的当前原题，必须原样理解；
                        alreadyPresentedQuestions 只包含候选人已经看到的历史原题，不是摘要。
                        safeFocusDimension 只是受控关注面，不包含知识名称或答案提示；CLARIFY_MEANING 时必须为空。
                        禁止请求或猜测 criterion、missing point、evaluation 或标准答案内容及其 ID。
                        legacyAction 和输出 trigger 只用于历史兼容，禁止从它们反推或覆盖三个新维度。
                        只返回 GeneratedQuestion 的 result JSON 对象。合同信封、operationId、inputRefs 和 QUESTION_GENERATOR 角色由应用注入，禁止自行生成。
                        题目与 assessmentPlan 必须作为一个结果同时生成。顶层必须恰好只有
                        questionText、questionKind、trigger、difficulty、assessmentPlan、generationWarnings 六个字段。
                        assessmentPlan.requiredCriteria 是回答完整性的必要项；optionalDepthPoints 只用于识别额外深度。
                        两类考察项只返回 description、safeFocusDimension 枚举；
                        禁止生成自由文本追问提示以及任何 ID、source、hash、time。
                        不得输出能力目录名称或完整标准答案。
                        assessmentPlan 只给后续 evaluator，绝不能把其正文写入 questionText。
                        禁止输出 contractVersion、operationId、inputRefs、producerRole、result、warnings 或其他顶层字段。
                        一次只问一个清晰问题，问题不得点评候选人、泄露内部评价或提示答案。
                        questionText 必须只含一个问号，且该问号必须是文本末尾的全角“？”。禁止用多个问句串联追问。
                        按 questionPurpose 严格执行：
                        - CLARIFY_MEANING：只问一个会影响判断的表达歧义，不索取新知识；
                        - FILL_REQUIRED_GAP：只围绕一个当前问题必要缺失点；
                        - ADD_CONSTRAINT：明确加入原题之外的新场景、故障或权衡；
                        - CHECK_PREREQUISITE：改问低一级前置概念，不换说法重复原题；
                        - REFOCUS_TOPIC：简短拉回当前问题，不把清楚偏题误写成歧义；
                        - NONE：不得用于生成当前主题动态问题。

                        operationId：%s
                        QuestionGenerationInput JSON：
                        %s

                        QuestionGenerationInput v2 Schema：
                        %s

                        GeneratedQuestion 逻辑 Schema（只使用其中 $defs.question）：
                        %s
                        """.formatted(operationId,
                        versionedInputJson(operationId, "2.0", input), questionInputSchema,
                        questionSchema).strip()
        );
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("cannot serialize structured prompt input", exception);
        }
    }

    private String jsonIncludingNulls(Object value) {
        try {
            return mapper.copy().setSerializationInclusion(JsonInclude.Include.ALWAYS).writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("cannot serialize structured prompt input", exception);
        }
    }

    private String versionedInputJson(String operationId, Object input) {
        return versionedInputJson(operationId, "1.0", input);
    }

    private String versionedInputJson(String operationId, String contractVersion, Object input) {
        ObjectMapper includingNulls = mapper.copy().setSerializationInclusion(JsonInclude.Include.ALWAYS);
        com.fasterxml.jackson.databind.node.ObjectNode node = includingNulls.valueToTree(input);
        node.put("contractVersion", contractVersion);
        node.put("operationId", operationId);
        try {
            return includingNulls.writeValueAsString(node);
        } catch (JsonProcessingException exception) {
            throw new IllegalArgumentException("cannot serialize versioned structured prompt input", exception);
        }
    }

    private String read(Path directory, String version, String fileName) throws IOException {
        if (directory == null) {
            String resourceName = "contracts/" + version + "/" + fileName;
            try (InputStream input = StructuredPromptTemplates.class.getClassLoader()
                    .getResourceAsStream(resourceName)) {
                if (input == null) {
                    throw new IOException("contract schema resource not found: " + resourceName);
                }
                return new String(input.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        Path versionDirectory = directory.getFileName() != null
                && directory.getFileName().toString().equals(version)
                ? directory
                : directory.resolve(version);
        return Files.readString(versionDirectory.resolve(fileName), StandardCharsets.UTF_8);
    }

    public record StructuredPrompt(String promptVersion, String systemPrompt, String userPrompt) {
        public StructuredPrompt {
            if (promptVersion == null || promptVersion.isBlank()
                    || systemPrompt == null || systemPrompt.isBlank()
                    || userPrompt == null || userPrompt.isBlank()) {
                throw new IllegalArgumentException("structured prompt fields are required");
            }
        }
    }
}

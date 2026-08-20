# 回合决策正交化设计与迁移方案

| 文档属性 | 内容 |
| --- | --- |
| 版本 | `1.0` |
| 状态 | `APPROVED_FOR_IMPLEMENTATION` |
| 确认时间 | `2026-07-30` |
| 确认人 | `repository-owner` |
| 适用范围 | 阶段 1 回答评价、回合决策、问题生成和 I5 评测迁移 |
| 取代内容 | 取代“由模型直接从五动作中选择 `suggestedAction`”的设计 |
| 不授权 | 真实付费调用、修改 `eval/single-turn/cases.v1.json`、降低既有验收阈值 |

## 1. 已确认结论

模型只负责输出对候选人回答的评价事实，不再直接选择
`CLARIFY`、`FOLLOW_UP`、`DEEPEN`、`SIMPLIFY`、`SWITCH_TOPIC`。

确定性系统根据评价事实和可信会话状态，分别决定三个正交维度：

1. **主题去留**：继续当前主题、切换主题或结束面试；
2. **难度方向**：降低、保持、提高、使用下一主题计划难度或不适用；
3. **提问目的**：问清楚、补关键点、增加挑战、检查基础、拉回主题或不生成问题。

旧五动作在迁移期继续存在，但只作为系统计算得到的兼容字段，供现有问题生成、日志、审查和历史评测读取；它不再是模型能力，也不再是新合同的决策源。

## 2. 为什么要拆分

旧五动作把“去哪里”“难度怎么变”“下一问想解决什么”混成一个标签。一个问题既可能是继续当前主题，也可能降低难度；模型容易把所有继续提问都归为 `FOLLOW_UP`。

拆分后：

- 模型错误只表现为评价事实错误；
- 策略错误只表现为规则映射错误；
- 生成错误只表现为问题没有执行既定目的；
- 三类问题可以分别测试、记录和修复。

## 3. 模型评价事实合同

### 3.1 输入

`AnswerEvaluationInput` 继续包含：

- 当前问题、显式考察范围、题型和当前难度；
- 候选人的本轮不可变回答；
- 当前主题内最多两轮的精简上下文；
- 与当前问题直接相关的能力节点、经历证据和评分要点；
- 当前问题的 `requiredPointRefs[]`，即回答到什么程度算满足原题；
- 只读状态摘要；模型不得据此决定流程。

`SKIPPED` 仍由应用层直接处理，不调用模型。

### 3.2 输出

`AnswerEvaluationFacts` 保留现有评价枚举，并新增或收紧以下事实字段：

| 字段 | 合法值/约束 | 作用 |
| --- | --- | --- |
| `answerStatus` | `NORMAL`、`PARTIAL`、`DO_NOT_KNOW`、`OFF_TOPIC` | 回答形态 |
| `relevance` | `RELEVANT`、`PARTIALLY_RELEVANT`、`OFF_TOPIC`、`UNKNOWN` | 是否回应当前问题 |
| `correctness` | `CORRECT`、`MOSTLY_CORRECT`、`INCORRECT`、`UNKNOWN` | 技术正确性 |
| `completeness` | `COMPLETE`、`PARTIAL`、`INSUFFICIENT`、`UNKNOWN` | 只按当前问题必要范围评价 |
| `depth` | `DEEP`、`EXPECTED`、`SHALLOW`、`UNKNOWN` | 相对当前难度的深度 |
| `confidence` | `HIGH`、`MEDIUM`、`LOW` | 评价可信度，不单独等同于“需要澄清” |
| `interpretability` | `CLEAR`、`AMBIGUOUS`、`CONTRADICTORY` | 候选人的主张能否被可靠地唯一解释 |
| `evidence[]` | 可在回答中定位的短摘录 | 支撑上述事实 |
| `clarificationNeeds[]` | 见下表 | 表达理解障碍，不是知识缺口 |
| `missingRequiredPoints[]` | 见下表 | 当前问题必要范围内的知识缺口 |
| `difficultyFit` | `AT_LEVEL`、`NEEDS_PREREQUISITE_CHECK`、`UNKNOWN` | 当前难度能否继续有效考察 |
| `coverageAssessment` | `INSUFFICIENT`、`SUFFICIENT`、`UNKNOWN` | 当前主题是否已经问够 |

`clarificationNeeds[]` 每项至少包含：

| 字段 | 约束 |
| --- | --- |
| `id` | 本次评价内唯一 |
| `evidenceRef` | 指向回答证据 |
| `unresolvedMeaning` | 具体说明哪个对象、口径、因果或主张无法唯一解释 |
| `judgmentImpact` | `BLOCKS_EVALUATION` 或 `NON_BLOCKING` |

`missingRequiredPoints[]` 每项至少包含：

| 字段 | 约束 |
| --- | --- |
| `id` | 本次评价内唯一 |
| `description` | 缺失的必要点短描述，不得包含完整标准答案 |
| `requirementRef` | 必须引用当前问题的 `requiredPointRefs[]` |
| `capabilityRef` | 可空；存在时必须来自输入能力节点 |

### 3.3 “问清楚”和“补关键点”的唯一分界

使用两步判断：

1. 候选人的现有主张能否被准确复述成含义唯一的一句话？
2. 不要求候选人补充新知识，只把原话说明确后，能否评价其正确性和完整性？

只要存在 `judgmentImpact=BLOCKS_EVALUATION` 的澄清项，就属于**问清楚**。它解决“候选人到底在说什么”，不能引入新的知识范围。

只有在主张可可靠理解，并且 `missingRequiredPoints[]` 能引用当前问题的必要点时，才属于**补关键点**。它解决“候选人表达清楚但说少了什么”。

两者同时出现时：

- 阻塞评价的歧义优先，先问清楚；
- 不影响评价的措辞含糊不占用一轮澄清，继续按必要缺失点补问；
- “我不知道”“具体条件记不清”“明确错误”和“清楚地偏题”都不是表达歧义。

## 4. 系统决策合同

### 4.1 三个正交维度

`TurnDecision` 由确定性 `DecisionPolicy` 产生：

| 维度 | 合法值 |
| --- | --- |
| `topicDirective` | `CONTINUE_CURRENT`、`SWITCH_TOPIC`、`END_INTERVIEW` |
| `difficultyDirective` | `LOWER`、`KEEP`、`RAISE`、`FROM_NEXT_TOPIC_PLAN`、`NONE` |
| `questionPurpose` | `CLARIFY_MEANING`、`FILL_REQUIRED_GAP`、`ADD_CONSTRAINT`、`CHECK_PREREQUISITE`、`REFOCUS_TOPIC`、`NONE` |

并记录：

- `difficultyBefore`、`difficultyAfter`；
- `focusRefs[]`：只能引用阻塞澄清项、必要缺失点、能力节点或下一主题目标；
- `reasonCode`：命中的首个确定性规则；
- `closeCurrentTopic`、`endInterview`、`nextTopicId`；
- `legacyAction`：迁移期由系统计算的兼容五动作；
- `shortDecisionBasis`：仅使用结构化事实和状态的短说明。

模型不得输出上述任何决策字段。

### 4.2 合法组合

| 主题去留 | 难度方向 | 提问目的 | 适用情形 |
| --- | --- | --- | --- |
| `CONTINUE_CURRENT` | `KEEP` | `CLARIFY_MEANING` | 存在阻塞评价的歧义 |
| `CONTINUE_CURRENT` | `KEEP` | `FILL_REQUIRED_GAP` | 回答可理解、方向可继续，缺当前问题必要点 |
| `CONTINUE_CURRENT` | `RAISE` | `ADD_CONSTRAINT` | 原题已满足，主题仍值得增加新约束 |
| `CONTINUE_CURRENT` | `LOWER` | `CHECK_PREREQUISITE` | 当前难度无法有效回答，且允许降一级 |
| `CONTINUE_CURRENT` | `KEEP` | `REFOCUS_TOPIC` | 第一次清楚地偏题，且仍有安全追问额度 |
| `SWITCH_TOPIC` | `FROM_NEXT_TOPIC_PLAN` | `NONE` | 关闭当前主题并生成下一主题主问题 |
| `END_INTERVIEW` | `NONE` | `NONE` | 用户结束、计划完成、达到全场上限或最后主题关闭 |

其他组合均非法。`RAISE` 在 `ADVANCED` 时由难度解析器封顶为 `ADVANCED`，但仍记录提高考察要求的意图；`LOWER` 在 `BASIC` 时非法。

### 4.3 决策优先级

前一条固定结果后，不继续执行低优先级规则：

1. 用户主动结束：`END_INTERVIEW/NONE/NONE`，不调用评价和问题生成；
2. 处理当前回答后达到全场问题上限：`END_INTERVIEW/NONE/NONE`；
3. `SKIPPED`：切换主题；若已是最后主题则结束；
4. 当前主题已达到两次动态追问：切换主题；若已是最后主题则结束；
5. 剩余问题槽必须保留给未开始主题：切换主题；
6. `DO_NOT_KNOW` 且已在 `BASIC` 或已经简化：切换主题；
7. `DO_NOT_KNOW`、当前高于 `BASIC` 且未简化：继续、降低、检查基础；
8. 连续第二次偏题：切换主题；
9. 第一次偏题：若回答本身存在阻塞歧义则问清楚，否则拉回主题；无追问额度则切换；
10. 存在阻塞评价的澄清项：继续、保持、问清楚；
11. 评价置信度低但没有可问清的具体歧义：不伪造澄清问题；切换主题，并避免据此产生负面主题结果；
12. 回答含义清楚、方向可继续且缺少必要点：继续、保持、补关键点；
13. 当前难度明显无法形成有效回答且允许降级：继续、降低、检查基础；
14. 原题正确完整、主题覆盖不足：继续、提高、增加挑战；
15. 主题覆盖充分或没有安全后续问题：切换主题；若已是最后主题则结束。

系统输入不完整或评价字段冲突时不得猜测。进入有限重试/失败流程，或在已有规则允许时选择不产生负面结论的安全切换。

## 5. 旧五动作兼容映射

兼容映射只发生在确定性决策之后：

| 新决策组合 | `legacyAction` |
| --- | --- |
| `CONTINUE_CURRENT + KEEP + CLARIFY_MEANING` | `CLARIFY` |
| `CONTINUE_CURRENT + KEEP + REFOCUS_TOPIC` | `CLARIFY`（仅为历史兼容近似） |
| `CONTINUE_CURRENT + KEEP + FILL_REQUIRED_GAP` | `FOLLOW_UP` |
| `CONTINUE_CURRENT + RAISE + ADD_CONSTRAINT` | `DEEPEN` |
| `CONTINUE_CURRENT + LOWER + CHECK_PREREQUISITE` | `SIMPLIFY` |
| `SWITCH_TOPIC + FROM_NEXT_TOPIC_PLAN + NONE` | `SWITCH_TOPIC` |
| `END_INTERVIEW + NONE + NONE` | `SWITCH_TOPIC`（仅在旧事件合同要求动作值时写入） |

兼容期必须满足：

- `legacyAction` 只能由同一个纯函数映射产生；
- 不再存在模型 `suggestedAction`、`suggestedDifficulty` 或“允许动作集合覆盖模型建议”的业务语义；
- 旧字段若仍保留，应标记来源为 `SYSTEM_DERIVED_COMPATIBILITY`；
- `REFOCUS_TOPIC` 映射为 `CLARIFY` 只为兼容，不得反过来把清楚偏题定义为表达含糊；
- 新代码、指标和问题生成不得再从 `legacyAction` 反推三个新维度。

## 6. 问题生成合同

`QuestionGenerationInput` 直接接收已确定的：

- `topicDirective`、`difficultyDirective`、`questionPurpose`；
- `difficultyAfter`、当前或下一主题；
- `focusRefs[]` 及其最小必要内容；
- 已问问题摘要和规范化指纹；
- 单一问题、简体中文、不点评、不提示答案、不泄露内部评价等约束。

问题生成器不能重新选择主题、难度或目的。

不同目的的生成要求：

- `CLARIFY_MEANING`：只问一个会影响判断的歧义，不索取新知识；
- `FILL_REQUIRED_GAP`：只围绕一个当前问题必要缺失点；
- `ADD_CONSTRAINT`：明确加入原题之外的新场景或权衡；
- `CHECK_PREREQUISITE`：改问低一级前置概念，不换说法重复原题；
- `REFOCUS_TOPIC`：简短拉回当前问题，不把偏题误写成歧义；
- `NONE`：当前回合不生成当前主题动态问题。

## 7. 审查与持久化

每一轮至少分别记录：

1. 原始但已结构化校验的 `AnswerEvaluationFacts`；
2. 决策前可信状态快照的引用；
3. 三个正交维度、命中规则和目标引用；
4. 兼容动作及 `SYSTEM_DERIVED_COMPATIBILITY` 来源；
5. 问题生成输入、校验结果和提交结果。

不得记录模型隐藏思考、完整标准答案、API Key 或未脱敏原始材料。

## 8. 分阶段迁移

### M0：文档冻结

- 本文档、产品决策、工程设计和 I5 交接保持一致；
- 五动作 v1.0 保留为历史和兼容映射依据；
- 不修改代码、`cases.v1.json` 或真实调用预算。

### M1：新增领域类型和纯策略

- 新增 `AnswerEvaluationFacts`、`TurnDecision` 三维枚举和兼容映射器；
- 先以现有评价结构适配新事实，保持外部行为不变；
- 用表驱动测试覆盖所有合法组合、非法组合、优先级和难度边界。

### M2：切换模型合同

- 发布新的评价提示和 Schema，只允许模型输出评价事实；
- 删除模型动作建议的提示、解析和重试语义；
- 由 `DecisionPolicy` 唯一产生三维决策和兼容动作；
- 默认测试仍完全离线。

### M3：切换问题生成和审查链

- 问题生成器改为消费三维决策和 `focusRefs[]`；
- 审查事件同时记录新字段和兼容动作；
- 不再允许业务逻辑读取兼容动作来推进状态。

### M4：建立评测 v2

- 保留 `cases.v1.json`、原 SHA 和历史报告，不修改或重解释其分数；
- 新建带完整状态和事实标签的 `cases.v2.json`；
- 新指标分别评价事实提取、确定性决策、问题目的执行和硬规则；
- v1 的五动作命中率仅作历史兼容回归，不作为新模型核心门槛。

### M5：影子对比与清理

- 先离线回放旧报告，比较旧动作与新三维决策；
- 只有仓库所有者另行明确授权，才可进行小额真实调用；
- 兼容字段至少保留到 I5 v2 验收和历史读取验证完成，再单独决定删除时间。

## 9. 验收条件

### 9.1 实现验收

- 模型响应合同中不再包含动作、难度建议或流程字段；
- 所有决策均可由“评价事实 + 状态快照”确定性重放；
- 合法组合、非法组合、优先级、难度地板/天花板和最后主题均有自动化测试；
- “问清楚/补关键点”边界至少覆盖：阻塞歧义、非阻塞措辞、明确知识缺失、明确不会、明确错误和清楚偏题；
- 问题生成器不能覆盖主题、难度或目的；
- 新审查记录可追溯到事实、规则和焦点引用；
- 旧日志/报告仍可通过兼容字段读取；
- 默认构建和测试不访问网络。

### 9.2 I5 v2 验收

- 有限重试后的结构成功率继续不低于 95%；
- 所有结构成功样本的确定性组合和硬规则通过率为 100%；
- 用户确认的相关且方向合理问题比例继续不低于 80%；
- 事实标签及“问题是否执行既定目的”的新语义阈值，必须在 `cases.v2.json` 冻结前由仓库所有者另行确认；
- 未确认 v2 数据集和阈值前，不得启动正式付费评测，也不得宣称 I5 已通过。

## 10. 不变量与变更控制

迁移不得改变：

- 每主题最多一个主问题和两次动态追问；
- 全场最多 12 问，并优先为未开始主题保留主问题名额；
- 一次只向候选人展示一个问题；
- 难度只允许 `BASIC`、`INTERMEDIATE`、`ADVANCED`，一次最多跨一个相邻等级；
- `SKIPPED` 不调用评价模型；
- 用户主动结束、终态只读、事务提交、幂等、失败不推进等既有状态机约束；
- 不向候选人展示内部评价、答案或明显提示；
- `eval/single-turn/cases.v1.json` 的内容、冻结状态和 SHA。

任何后续语义变化必须增加文档版本，记录原因、确认人、时间、受影响字段和评测版本，不得只通过修改提示词暗中改变决策。

## 11. 确认记录

`2026-07-30`，仓库所有者确认：

- 接受按主题去留、难度变化和提问目的拆分的正交方案；
- 接受模型只输出评价事实、系统确定性产生决策；
- 确认“问清楚”处理阻塞理解的歧义，“补关键点”处理含义清楚后的必要知识缺口；
- 接受旧五动作作为迁移期兼容映射，不再作为模型直接分类目标；
- 要求先完成文档与开发规划，再进入代码变更；
- 本确认不授权真实付费调用，也不授权修改冻结的 `cases.v1.json`。

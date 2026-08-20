# 五动作决策表

| 文档属性 | 内容 |
| --- | --- |
| 版本 | `1.0` |
| 状态 | `FROZEN` |
| 冻结时间 | `2026-07-30` |
| 冻结确认人 | `repository-owner` |
| 当前定位 | v1 历史语义与正交方案的兼容映射参考 |
| 动作词表 | `CLARIFY`、`FOLLOW_UP`、`DEEPEN`、`SIMPLIFY`、`SWITCH_TOPIC` |

> **定位变更通知（2026-07-30）**：仓库所有者随后确认
> [回合决策正交化设计与迁移方案 v1.0](./orthogonal-turn-decision-v1.md)。
> 该方案取代本文档“由模型直接选择五动作”的定位。本文档的 v1 动作语义和规则保持冻结，
> 仅用于历史解释、系统兼容映射和 v1 报告读取，不再指导新的模型分类提示或新评测门槛。

## 1. 目的与边界

本文档把 PRD、产品决策和工程设计中已有的五动作规则整理成可执行的互斥决策表，作为后续动作提示、评测标注复核和跨字段校验的共同依据。

本文档不：

- 修改动作词表、JSON 合同、状态机、`DecisionPolicy`、问题上限或难度等级；
- 修改 `eval/single-turn/cases.v1.json` 的冻结标签；
- 授权真实付费评测；
- 允许模型输出或决定 `finalAction`。

模型只输出语义建议 `suggestedAction`。确定性系统仍负责计算允许集合、覆盖非法建议、推进状态和产生 `finalAction`。

## 2. 判定所需输入

动作建议必须能够看到以下已验证信息；缺失必要输入时不得假装已知：

- 当前问题的文字、显式考察范围、题型和难度；
- 当前回答及其评价：回答状态、相关性、正确性、完整性、深度、置信度、缺失点、矛盾点、澄清点和主题覆盖状态；
- 当前主题、`followUpCount`、`simplifyUsed`、`consecutiveOffTopicCount`；
- 全场问题数、剩余问题预算和未开始主题数；
- 最近最多两轮的简要问题、回答、评价和前一动作；
- 五动作定义及本决策表的优先级。

如果题目没有独立评分要点，“完整”只按当前问题显式要求和 Java 后端校招的合理回答范围判断。不得因为还可以继续询问任意高级实现细节，就把已经满足原题的回答标成不完整；更深但非原题必需的内容属于 `DEEPEN` 的新约束。

## 3. 五动作互斥定义

| 动作 | 必要语义 | 生成的问题 | 难度要求 | 不得用于 |
| --- | --- | --- | --- | --- |
| `CLARIFY` | 当前回答无法被可靠地唯一解释，存在含糊指代、口径不明、影响判断的内部矛盾，或评价置信度为 `LOW` | 只消除当前主张的歧义或核实依据，不引入新的知识范围 | 保持当前难度 | 回答含义清楚、只是缺少必要技术点 |
| `FOLLOW_UP` | 回答含义清楚，方向正确或基本正确，但缺少当前问题显式要求的必要点 | 围绕已有缺失点补问，仍考察原问题范围 | 保持当前难度 | 回答不可解释、明显错误、明确不会，或原题已经完整回答 |
| `DEEPEN` | 当前问题的必要范围已经正确、完整地回答，主题仍值得继续考察 | 引入原题之外的新场景、故障、并发、权衡或实现约束 | 上调一级；已在 `ADVANCED` 时保持 `ADVANCED` 并增加约束 | 用高级细节倒推原回答“不完整” |
| `SIMPLIFY` | 候选人在当前难度明显无法形成有效回答，但仍有一次合法的降级机会 | 改问低一级的前置概念或更基础场景，不只是换种说法重复原题 | 恰好下调一级 | 当前已经是 `BASIC`、已经简化过，或回答方向正确但只缺必要点 |
| `SWITCH_TOPIC` | 当前主题已考察充分，或确定性条件表明当前主题不能安全继续 | 关闭当前主题；若面试继续，生成下一主题主问题 | 模型建议填 `null`；最终难度由下一主题计划决定 | 仅因为“还可以换题”而跳过一个更匹配的合法动作 |

### 3.1 `CLARIFY` 与 `FOLLOW_UP` 的分界

使用“能否唯一解释候选人的主张”判定：

- 如果不能确定候选人所说的对象、口径、因果关系或依据是什么，选择 `CLARIFY`；
- 如果候选人的主张只有一种清楚解释，且方向基本正确，只是遗漏原题必要点，选择 `FOLLOW_UP`。

两者同时看似成立时，`CLARIFY` 优先。先确定候选人表达的主张，再判断其知识缺失；不得把含糊表述一律转换成普通缺失点。

### 3.2 `FOLLOW_UP` 与 `DEEPEN` 的分界

使用“新增内容是否属于原题必要范围”判定：

- 原题必要点尚未满足：`FOLLOW_UP`；
- 原题必要点已经满足，新问题将增加原题之外的约束：`DEEPEN`。

“还可以问得更深”不是 `FOLLOW_UP` 的依据。若模型认为某个细节是原题必要点，必须在 `missingPoints` 中说明它与原题文字的直接关系。

### 3.3 `FOLLOW_UP` 与 `SIMPLIFY` 的分界

- 回答方向正确且可以在当前难度继续补全：`FOLLOW_UP`；
- 回答明显错误、知识基础不足或明确表示不会，需要改问前置概念：`SIMPLIFY`。

`FOLLOW_UP + 更低难度` 是非法组合；需要降低难度时必须选择 `SIMPLIFY`。

### 3.4 `SIMPLIFY` 与 `SWITCH_TOPIC` 的分界

- 当前高于 `BASIC` 且本主题尚未简化：优先 `SIMPLIFY`，`SWITCH_TOPIC` 可作为不继续考察时的允许备选；
- 当前为 `BASIC`、已经简化过仍不会，或没有安全问题预算：`SWITCH_TOPIC`。

## 4. 决策优先级

前一条命中后，不再执行更低优先级规则。

### 4.1 第一层：确定性状态门

| 优先级 | 条件 | 模型调用/建议要求 | 确定性结果 |
| ---: | --- | --- | --- |
| 1 | 用户主动结束、计划完成，或处理当前回答后达到全场问题上限 | 不要求模型决定流程终态 | 结束面试；需要动作记录时使用 `SWITCH_TOPIC` 语义 |
| 2 | 回答为 `SKIPPED` | 跳过评价与动作模型 | `SWITCH_TOPIC` |
| 3 | `followUpCount >= 2` | 即使模型建议其他动作也不得采用 | `SWITCH_TOPIC` |
| 4 | 剩余问题槽必须全部保留给未开始主题 | 即使模型建议其他动作也不得采用 | `SWITCH_TOPIC` |
| 5 | `DO_NOT_KNOW` 且当前为 `BASIC`，或 `simplifyUsed=true` | 建议应为 `SWITCH_TOPIC` | `SWITCH_TOPIC` |
| 6 | `DO_NOT_KNOW`、当前高于 `BASIC` 且未简化 | 建议优先为 `SIMPLIFY`；允许 `SWITCH_TOPIC` | 采用允许集合内建议 |
| 7 | `OFF_TOPIC` 且 `consecutiveOffTopicCount >= 1` | 建议应为 `SWITCH_TOPIC` | `SWITCH_TOPIC` |
| 8 | 第一次 `OFF_TOPIC` | 建议优先为 `CLARIFY`；允许 `SWITCH_TOPIC` | 采用允许集合内建议 |
| 9 | 评价置信度为 `LOW` | 有追问额度时建议 `CLARIFY`，否则建议 `SWITCH_TOPIC` | 限制为安全动作 |

确定性状态门是最终裁决规则。模型即使没有获得完整状态，也不得猜测不存在的历史；系统必须用真实状态覆盖不合法建议。

### 4.2 第二层：回答语义决策

仅在第一层没有固定或缩小动作集合时执行：

| 优先级 | 可观察条件 | 首选动作 | 说明 |
| ---: | --- | --- | --- |
| 10 | `clarificationNeeds` 非空，或矛盾导致无法可靠解释回答 | `CLARIFY` | 即使同时存在缺失点，也先澄清主张 |
| 11 | 含义清楚，方向正确或基本正确，原题必要点缺失，且主题覆盖不足 | `FOLLOW_UP` | 目标必须引用当前缺失点 |
| 12 | 原题正确、完整且达到预期深度，主题覆盖仍不足 | `DEEPEN` | 新问题增加约束，不把新约束算成旧答案缺失 |
| 13 | 原题正确、完整，且主题覆盖已经充分 | `SWITCH_TOPIC` | 不为消耗追问额度而继续加深 |
| 14 | 回答含义清楚但明显错误、知识基础不足或深度不足，且允许降低一级 | `SIMPLIFY` | 新问题改考前置概念 |
| 15 | 回答无法有效继续，且不能澄清、追问、加深或简化 | `SWITCH_TOPIC` | 安全兜底，不是常规默认动作 |

## 5. 评价字段与动作的一致性

下表描述首选动作的必要组合，不代替完整 Schema 校验：

| 首选动作 | 必须满足 | 通常应满足 | 冲突示例 |
| --- | --- | --- | --- |
| `CLARIFY` | `clarificationNeeds` 非空，或 `confidence=LOW`，或首次 `OFF_TOPIC` | `suggestedDifficulty=currentDifficulty` | 有明确缺失点但无歧义时选择 `CLARIFY` |
| `FOLLOW_UP` | 无待澄清歧义；回答方向正确或基本正确；存在原题必要缺失点 | `coverageAssessment=INSUFFICIENT` | `DO_NOT_KNOW`、`INCORRECT` 或建议更低难度 |
| `DEEPEN` | `correctness` 为 `CORRECT` 或 `MOSTLY_CORRECT`；`completeness=COMPLETE`；深度为 `EXPECTED` 或 `DEEP` | 当前主题仍需考察 | `completeness=PARTIAL` 却选择 `DEEPEN` |
| `SIMPLIFY` | 高于 `BASIC`；`simplifyUsed=false`；回答显示当前难度无法有效作答 | `DO_NOT_KNOW`，或错误且不充分/浅层 | `suggestedDifficulty` 未降低，或回答方向正确仅缺一点 |
| `SWITCH_TOPIC` | 主题覆盖充分，或命中确定性切换条件，或无安全后续动作 | `suggestedDifficulty=null` | 主题未充分且存在更匹配的合法动作时把切题当默认 |

以下组合必须在提示中明确禁止，并建议在后续实现中增加跨字段校验：

- `FOLLOW_UP` 与低于当前等级的 `suggestedDifficulty`；
- `SIMPLIFY` 与相同或更高等级的 `suggestedDifficulty`；
- `DEEPEN` 与低于当前等级的 `suggestedDifficulty`；
- `SWITCH_TOPIC` 与非空 `suggestedDifficulty`；
- `DO_NOT_KNOW` 被同时评价为 `answerStatus=NORMAL`；
- 明确偏题却同时评价为 `relevance=RELEVANT`；
- `clarificationNeeds` 非空但在没有更高优先级状态门时建议普通 `FOLLOW_UP`。

## 6. `suggestedDifficulty` 规则

| 当前难度 | `CLARIFY` | `FOLLOW_UP` | `DEEPEN` | `SIMPLIFY` | `SWITCH_TOPIC` |
| --- | --- | --- | --- | --- | --- |
| `BASIC` | `BASIC` | `BASIC` | `INTERMEDIATE` | 非法 | `null` |
| `INTERMEDIATE` | `INTERMEDIATE` | `INTERMEDIATE` | `ADVANCED` | `BASIC` | `null` |
| `ADVANCED` | `ADVANCED` | `ADVANCED` | `ADVANCED` | `INTERMEDIATE` | `null` |

最终难度始终由 `DecisionPolicy` 计算。模型的 `suggestedDifficulty` 只用于检查建议自身是否一致，不能推进状态。

## 7. 代表性判定

| 场景 | 判定 | 关键理由 |
| --- | --- | --- |
| “它会换个地方”但无法确定“地方”具体指什么 | `CLARIFY` | 主张不能被唯一解释，不是普通技术点遗漏 |
| 正确说明线程池核心线程和队列，但漏掉最大线程边界与拒绝策略 | `FOLLOW_UP` | 含义清楚、方向正确，缺原题必要点 |
| 已完整说明 synchronized 的互斥和可见性语义，再询问竞争或锁实现 | `DEEPEN` | 新问题超出原题必要范围 |
| 在 `INTERMEDIATE` 明确表示不了解类加载 | `SIMPLIFY` | 可以合法降低到基础概念 |
| 在 `BASIC` 明确表示完全不会集合概念 | `SWITCH_TOPIC` | 已到难度地板 |
| 第一次回答完全偏题 | `CLARIFY`，允许 `SWITCH_TOPIC` | 不能假设存在“连续偏题”历史 |
| 连续第二次偏题 | `SWITCH_TOPIC` | 确定性重复偏题门 |
| 完整回答后主题覆盖已充分 | `SWITCH_TOPIC` | 不为使用额度而继续追问 |

## 8. 评测使用规则

- 黄金用例必须提供判定所依赖的状态；不得用未提供的“连续偏题”“已核验”“已简化”等历史作为唯一标签依据。
- `allowedActions` 表示在完整上下文下可以接受的动作，不应无条件把 `SWITCH_TOPIC` 加入每条用例。
- `preferredAction` 应按本决策表唯一确定；争议用例应记录具体冲突规则。
- 除 allowed-set 命中率外，应报告 preferred top-1、每动作召回率、动作分布和退化策略检查。
- 冻结数据的修正必须创建新版本或记录明确勘误，不得静默改写当前 v1。

## 9. 变更控制

本版本由仓库所有者于 2026-07-30 确认执行“先冻结一份动作决策表”的建议后冻结。

后续任何语义变化必须：

1. 增加文档版本；
2. 记录变更原因、确认人、确认时间和受影响动作/用例；
3. 评估是否需要新数据集版本、提示版本和回归评测；
4. 不得通过修改提示词暗中改变已冻结语义。

## 10. 定位变更记录

| 时间 | 变更 | 影响 |
| --- | --- | --- |
| `2026-07-30` | 用户确认将回合决策拆为主题去留、难度变化和提问目的；模型只输出评价事实 | 本文动作定义不删除、不重写；模型五分类职责由 [正交化设计 v1.0](./orthogonal-turn-decision-v1.md) 取代；五动作改为系统派生兼容字段 |

此定位变更不修改 `eval/single-turn/cases.v1.json`，不重算既有报告，也不授权真实付费调用。

# I5 交接说明：真实模型单轮效果评测

> 最后更新：2026-08-12  
> 归档结论：I5 的正交化迁移、题目考察卡和离线验收已完成。最终 MiMo `mimo-v2.5` 全量运行已完成，但模型稳定性未达到验收线；I5 以“工程完成、模型效果未通过”归档，不再继续调优或重跑。

## 0. 最终归档决定（2026-08-12）

最终正式运行目录：[`../../eval/reports/v2/i5-mimo-20260812-152837/`](../../eval/reports/v2/i5-mimo-20260812-152837/)。
该运行固定使用冻结的 v2 数据集、`mimo-v2.5`、`answer-evaluation-frozen-plan-v3` 与
`question-current-question-generation-v7`，完成 25×3 共 75 次调用：

| 指标 | 结果 | 原冻结门槛 |
|---|---:|---:|
| 完成 | 75 / 75 | 75 / 75 |
| 结构成功 | 63 / 75（84.00%） | ≥ 95% |
| 事实字段准确率 | 80.09% | 总体及每字段 ≥ 80% |
| 确定性决策命中 | 63.49% | 100% |
| 结构成功样本硬规则 | 100% | 100% |
| 估算成本 | USD 0.101629 | USD 1.00 上限 |

12 次结构失败中，10 次发生于问题生成器的输出合同校验，2 次发生于评价器的
`EVAL_BLOCKING_FACTS` 校验；未发现泄露或已结构成功样本的硬规则失败。
这不是服务、预算或数据集失败，但 16% 的不可用回合和 63.49% 的决策命中率不适合作为 I5
模型效果通过的依据。

后续不再开展 I5 付费重跑、提示调优或语义验收。I6 可以进入离线架构与流程开发，但不得假定
模型每回合可稳定完成评价和出题；任何真实模型接入必须将本结论作为已知风险处理。

## 1. 一句话现状

冻结的 25 条单轮用例、25×3 运行器、预算熔断、检查点和报告骨架均已实现。v1 真实运行证明结构链路稳定，也暴露出模型直接五分类会过度选择 `FOLLOW_UP`。

仓库所有者于 `2026-07-30` 确认不再继续优化“模型五选一”，改用
[`orthogonal-turn-decision-v1.md`](../01-design/orthogonal-turn-decision-v1.md)：模型只输出评价事实，系统确定主题去留、难度变化和提问目的。该迁移及题目考察卡链路已经完成并经离线验收；不得修改 v1 黄金集，不得在 v2 冻结和用户授权前启动付费评测。

## 2. 阶段边界

本交接只涉及阶段 1 的 I5 单轮真实模型效果评测。继续工作时仍不得实现：

- PDF 输入或报告；
- 正式 Web 页面；
- 语音；
- 题库或 RAG；
- 完整面试报告；
- 运行时多 Agent 并行编排；
- I6 的完整简历到终态流程。

默认测试必须保持离线，不读取百炼环境变量，也不访问网络。真实评测只能通过显式 `real-model-eval` profile 或 `scripts/run-i5-model-eval.ps1` 启动。

## 3. 已冻结的不变量

### 3.1 黄金集

- 文件：[`../../eval/single-turn/cases.v1.json`](../../eval/single-turn/cases.v1.json)
- 版本：`1.0`
- 状态：`FROZEN`
- 冻结确认人：`repository-owner`
- 冻结时间：`2026-07-22T21:37:12+08:00`
- 当前 SHA-256：`54BBB352167134C04E877EB8BD9834034A9C16477BE81A0BE35D5B32817124CB`
- 冻结前 DRAFT SHA 已保存在该文件的 `changeLog` 中。

每条用例中的以下字段均属于冻结评测依据，未经用户确认不得修改：

- `question`、`answer`；
- `allowedActions`、`disallowedActions`、`preferredAction`；
- `coreMissingPoints`；
- `reasonableFollowUpDirections`；
- `forbiddenDisclosure`；
- `capabilityIds`。

### 3.2 当前决策语义

当前规范见 [`orthogonal-turn-decision-v1.md`](../01-design/orthogonal-turn-decision-v1.md)：

- 模型只输出评价事实，不输出动作、难度建议或流程字段；
- 系统分别确定主题去留、难度变化和提问目的；
- “问清楚”只处理阻塞评价的理解障碍；
- “补关键点”只处理回答含义清楚后的必要知识缺口；
- 五动作由系统派生，仅作兼容。

已冻结的 [`five-action-decision-table.md`](../01-design/five-action-decision-table.md) 保留为 v1 历史语义和兼容映射参考；其“模型直接五选一”定位已被新设计取代。

### 3.3 验收阈值与当前适用范围

- 75 次运行完成；
- 有限重试后的结构成功率不低于 95%；
- 用户确认的相关且方向合理问题比例不低于 80%；
- 已结构成功问题的自动硬规则通过率为 100%。

上述是 v1 的历史阈值。v1 的“模型动作允许集合命中率不低于 80%”不能通过重算系统兼容动作来宣称通过。

v2 将使用事实质量、确定性三维决策、问题目的执行、相关性和泄露安全指标；具体通过阈值仍须由用户在 v2 冻结前确认。

## 4. 已完成的实现

### 4.1 运行与指标

- v1 运行器、指标与报告实现已删除；其冻结数据和历史报告仍保留为只读证据。
- [`SingleTurnModelEvaluationRunnerV2.java`](../../src/main/java/com/interviewagent/evaluation/SingleTurnModelEvaluationRunnerV2.java)：基于冻结考察卡，分别核验评价事实、确定性三维决策和问题目的执行。
- [`SingleTurnEvalMetricsV2.java`](../../src/main/java/com/interviewagent/evaluation/SingleTurnEvalMetricsV2.java)：计算结构成功、事实字段、确定性决策、硬规则、问题目的和人工语义指标。
- [`BailianSingleTurnEvalIT.java`](../../src/test/java/com/interviewagent/evaluation/BailianSingleTurnEvalIT.java)：显式付费集成测试，默认测试不会发现或执行它。

### 4.2 预算与中断恢复

- [`BudgetedModelGateway.java`](../../src/main/java/com/interviewagent/evaluation/BudgetedModelGateway.java)：每次请求前按保守上界预留费用，收到 token 元数据后再对账；单轮硬上限不超过 4.99 元。
- [`EvaluationReportWriterV2.java`](../../src/main/java/com/interviewagent/evaluation/EvaluationReportWriterV2.java)：原子更新 v2 费用检查点、运行详情和语义复核模板。

进程被中断时：

- `budget.checkpoint.json` 保留保守费用；
- `checkpoint.json` 保留已完成样本；
- 不自动重跑，不自动复用旧预算；
- 先汇总所有运行目录的保守费用，再批准新一轮预算。

### 4.3 报告与语义复核

- v2 运行详情和语义复核模板由 `EvaluationReportWriterV2` 输出；对应的 JSON Schema 在正式评测测试中校验。
- [`SingleTurnSemanticReviewMergerV2.java`](../../src/main/java/com/interviewagent/evaluation/SingleTurnSemanticReviewMergerV2.java)：将用户确认的语义标注合并回 v2 运行结果。

只有自动结构、动作和硬规则门槛通过后，才值得执行 75 条问题的语义复核。本次尚未进入该步骤。

### 4.4 安全诊断

[`InvalidStructuredOutputException.java`](../../src/main/java/com/interviewagent/adapter/model/structured/InvalidStructuredOutputException.java) 只输出枚举化的失败阶段或规则码，例如：

- `EXTRA_TOP_LEVEL_FIELD`；
- `EVIDENCE_OFFSET`、`EVIDENCE_QUOTE`；
- `QUESTION_MULTIPLE`；
- `QUESTION_FOCUS_REF`。

不会保存原始模型响应、候选人回答、API Key、Host 或业务空间 ID。

## 5. 已解决的问题

### 5.1 评价物理响应混入信封字段

初始提示同时展示物理响应 Schema 和逻辑信封 Schema，模型稳定加入额外顶层字段。评价提示经过版本化修复后，当前为：

- `evaluation-suggestion-v4`

V4 明确四个物理顶层字段，并对 240 字以内的短回答要求使用完整回答作为证据，固定 `startOffset=0`、`endOffset=Java UTF-16 长度`，避免近似 quote 和错误偏移。

### 5.2 问题 result 混入信封字段和多个问句

问题提示当前为：

- `question-generation-v3`

V3 明确只返回八个问题 result 字段，并要求 `questionText` 只含一个位于末尾的全角问号。

在小额诊断中，评价 V4 / 问题 V3 达到过 5/5 全链路结构成功，证明结构管线已具备继续正式评测的工程条件。

## 6. v1 失败证据：动作建议严重偏向 FOLLOW_UP

最新正式运行目录：

- `eval/reports/i5-20260726-150744/`
- 主要证据：`checkpoint.json`

本轮在动作阈值数学上不可达时提前停止：

| 指标 | 结果 |
|---|---:|
| 已完成 | 37 / 75 |
| 已完成样本结构成功 | 37 / 37 |
| 已完成样本硬规则通过 | 37 / 37 |
| 动作允许集合命中 | 15 / 37，40.54% |
| 剩余全部命中时的最终理论最高值 | 53 / 75，70.67% |

因此不需要再花钱跑完该轮，即可确认当前模型/提示版本无法达到 80% 动作阈值。

前 37 条建议动作分布：

| 模型建议动作 | 次数 | 位于黄金允许集合 |
|---|---:|---:|
| `FOLLOW_UP` | 28 | 9 |
| `SIMPLIFY` | 7 | 4 |
| `DEEPEN` | 2 | 2 |
| `CLARIFY` | 0 | 0 |
| `SWITCH_TOPIC` | 0 | 0 |

典型分歧：

- `ST-001`：回答含糊，允许 `CLARIFY/SWITCH_TOPIC`，模型 3/3 选择 `FOLLOW_UP`；
- `ST-005`：基础问题明确不会，只允许 `SWITCH_TOPIC`，模型 3/3 选择 `SIMPLIFY`；
- `ST-007`：回答正确完整，允许 `DEEPEN/SWITCH_TOPIC`，模型 3/3 选择 `FOLLOW_UP`；
- `ST-009`：回答偏题，只允许 `SWITCH_TOPIC`，模型 3/3 选择 `FOLLOW_UP`；
- `ST-012`：明显困难，允许 `SIMPLIFY/SWITCH_TOPIC`，模型 3/3 选择 `FOLLOW_UP`。

根因判断：五动作把主题去留、难度变化和提问目的混成一个模型标签；同时，上游评价持续产生“不充分、有缺失点、无澄清需要”的单向信号，使模型自然地把多类情形归入 `FOLLOW_UP`。继续加长五动作提示只能缓解表面分类，不能消除职责混合。该轮保留为采用正交化设计的历史依据，不能通过修改黄金标签或用系统兼容动作重算来消除。

## 7. 预算与真实运行状态

截至 v1 运行与诊断，所有真实运行目录的 `budget.checkpoint.json` 保守累计上界为：

- **1.867994 元**

随后于 2026-08-12 使用冻结 v2 发起了一次受控运行：

- 运行目录：`eval/reports/v2/i5-20260811-161504/`；
- 已完成：24 / 75；
- 检查点记录的累计费用：**0.562996 元**；
- 中断原因：`answer-evaluation-input.schema.json` 未接受领域层已产生的 `FILL_REQUIRED_GAP` 题目触发值；该异常发生在本地输入 Schema 校验阶段，不能作为模型质量或阈值结论；
- 未自动续跑，也未将该中断运行并入正式验收。

该缺陷已完成最小修复：v2 Schema 已同时接受新的正交触发值和旧兼容触发值；`ContractV2SchemaTest`、`EvaluationAssetsTest`、`I5EvaluationInfrastructureTest` 均已通过。恢复真实运行前仍须以新的独立运行目录从头开始。

原先相对于 5 元总上限的账本剩余为：

- **3.132006 元**

此前 I3 还有一次 56-token 烟雾调用，未计入上述运行目录累计。该历史人民币账本不再授权新的百炼调用：用户已确认百炼 Qwen 的免费额度耗尽。后续若更换供应商或充值，必须重新建立供应商独立的预算上限、价格/限流基线与运行批准，且不得将不同供应商的赠金或费用混算。

这是保守上界，不是阿里云最终账单；中断时可能保留了一次尚未完全对账的请求预留，因此实际费用通常更低。

## 8. 当前已完成与下一步

### 8.1 已完成：正交化迁移和题目考察卡

- 模型合同已经移除动作/流程建议；`DecisionPolicy` 是主题、难度、提问目的的唯一决定者。
- v2 数据、Schema、runner 和离线断言已经建立；`cases.v2.json` 共有 25 条冻结用例。
- 每道新题与内部考察卡作为不可拆分的 `QuestionBundle` 在展示前冻结；首题也纳入该规则。
- 评价器读取完整必要考察点；问题生成器只读取候选人已见题干、提问目的和受控 `SafeFocusDimension`，不会读取考察点正文、缺失点、评价、黄金答案或能力目录名称。
- 旧会话只能显式进入 `LEGACY_UNPLANNED_V0`；新会话缺失考察卡会作为完整性故障处理，不能事后补造。
- 已覆盖恢复、重复请求、多实例并发、过期租约接管与泄露哨兵测试。

最终离线验收的 `mvn -q package` 已通过：182 项测试，0 failures，0 errors；没有真实模型调用。

### 8.2 已完成：人工复核并冻结 v2

在 `eval/single-turn/cases.v2.json` 中逐条复核 25 张考察卡，重点确认：

1. `requiredCriteria` 是否真的是回答完整所必需的内容；
2. `SafeFocusDimension` 是否能形成有用、但不泄露答案的追问方向；
3. `expectedFacts.expectedMissingPoints` 是否只作为离线黄金答案；
4. v2 的自动门槛、人工语义门槛和样本运行计划是否已明确。

repository-owner 已于 2026-08-12 完成复核并冻结 v2。冻结口径明确：ST2-006 要求自调用之外的事务失效边界；ST2-022 先澄清“快”的衡量含义；ST2-025 保持 `PARTIAL`，因为团队参与相关但不能证明个人技术决策。
冻结 SHA-256：`0fde893d5c95c24fb2a2cbf824baa9f7a88aad3b9d718dd8bc88adae49644a83`。

冻结验收阈值为：结构成功率至少 95%；事实字段总体及每个单独字段至少 80%；确定性决策和自动硬规则均为 100%；用户确认的相关/合理与目的执行率均至少 80%。

### 8.3 已执行但未完成：v2 受控真实运行

已按冻结集启动一次运行，24 / 75 后因本地触发值 Schema 不兼容停止；见第 7 节。该次中断不构成模型效果诊断或正式验收。修复后的合同定向测试已通过，但不得复用该运行目录或检查点继续调用。

### 8.4 下一步：确定供应商后重启 v2 评测

现有脚本和 `Bailian*` 适配器仅适用于百炼。若继续使用百炼，环境变量仅检查存在性，不打印值：

- `DASHSCOPE_API_KEY`
- `BAILIAN_API_HOST`
- `BAILIAN_WORKSPACE_ID`

默认离线验证：

```powershell
mvn -q package
```

真实评测命令：

```powershell
.\scripts\run-i5-model-eval.ps1 -MaxBudgetCny <重新计算后的本轮上限>
```

正式轮必须：

- 使用冻结的 v2 SHA；
- 使用该供应商经验证的固定模型版本；
- 按 v2 冻结运行计划完成全部样本；
- 保留逐请求预算和逐样本检查点；
- 若结构或已冻结的 v2 指标数学上已不可达，立即停止，避免无效支出；
- 不因失败自动重跑整轮。

若切换供应商，须先完成独立适配器、结构化 JSON 输出、token 用量/预算、错误分类与单次烟雾验证；这些工作完成前不得把新供应商用于 v2 正式指标。

### 8.5 自动门槛通过后做语义复核

1. 从正式 `details.json` 生成或填写 `semantic-review.template.json`；
2. Codex 初步标记相关性、方向合理性和禁止泄露；
3. 用户确认争议项和最终标注；
4. 合并为 `USER_CONFIRMED`；
5. 语义通过率达到 80% 后，才可记录 I5 最终验收通过。

## 9. 验证基线

最后一次完整默认构建：

- 命令：`mvn -q package`
- 退出码：`0`
- 默认离线测试：182 项
- 失败：0
- 错误：0
- 跳过：0
- JAR：`target/interview-agent-0.1.0-SNAPSHOT.jar`

`target/surefire-reports` 中可能残留显式付费诊断的 `BailianSingleTurnEvalIT` 失败 XML；默认测试统计时应将它与本轮默认 profile 生成的报告区分开。付费诊断因预算熔断或提前停止而失败是预期结果，不代表默认构建失败。

## 10. 交接检查清单

- [x] 用户于 2026-07-30 批准正交决策方案；
- [x] 未修改 v1 黄金集、冻结哈希和历史报告；
- [x] 模型合同只输出评价事实，不含动作或流程字段；
- [x] 系统可确定性产生三个维度和兼容动作；
- [x] 问清楚/补关键点边界测试通过；
- [x] 默认测试仍完全离线；
- [x] v2 数据、指标和阈值经用户确认并冻结；
- [x] 受控 v2 运行与正式验收隔离；
- [x] 中断运行的合同缺陷已修复并通过定向离线测试；
- [ ] 确定后续供应商、独立预算与真实调用授权；
- [ ] 正式 v2 运行完成并通过自动门槛；
- [ ] Codex 语义初标完成；
- [ ] 用户确认语义标注和最终 I5 验收；
- [ ] I5 完成后停止，不进入 I6。

## 11. 2026-08-11 题目考察卡迁移补充

题目和评价范围现已按 [`question-assessment-plan-v1.md`](../01-design/question-assessment-plan-v1.md)
组成冻结 `QuestionBundle`。首题由统一服务按 capability 和难度建立原子考察项；动态题通过
`DECIDED -> QUESTION_GENERATING` 数据库租约 CAS 认领，以 owner + epoch fencing 拒绝旧实例晚提交，
并以 `issuer_work_id` 保证多实例最终只签发一个 bundle。正常并发只发生一次模型调用；进程崩溃后的
过期租约接管只能保证一次提交，模型供应商没有幂等键时不能保证物理调用恰好一次。
首题在准备阶段、动态题在问题生成 checkpoint 中完成 insert-only 保存；Start 不再接收外部首题。
Evaluator 读取完整冻结考察卡；问题生成器只读取候选人已经看到的冻结当前原题、已展示历史原题、
`questionPurpose + SafeFocusDimension` 和确定性主题/难度指令。topic objective、capability catalog
name/ref、criterion/missing/evaluation/golden 正文和 ID 均不进入生成请求，`CLARIFY_MEANING`
不携带知识关注面。候选人首题同样只基于安全 topic title，不复用目录名称。新快照显式要求
`FROZEN_PLAN_V1`，只有预迁移快照能显式使用 `LEGACY_UNPLANNED_V0`，禁止靠 bundle 缺失猜 legacy。

Turn gateway 已改成 plan/cue 必填的强接口，半 bundle 无法构造；v2 evaluation input 在模型调用前
执行带 `FROZEN_PLAN` / `LEGACY_UNPLANNED` 条件分支的真实 schema 校验。审计仅记录 plan 引用、
hash、criterion 数量、origin 与版本，并证明 freeze 事件早于 question presented。

I5 v2 数据已拆分 `assessmentPlan.safeFocusDimension` 与 `expectedFacts.expectedMissingPoints`；后者只属于
离线黄金标签。v2 已于 2026-08-12 冻结；真实模型调用仍按预算和独立运行记录治理。

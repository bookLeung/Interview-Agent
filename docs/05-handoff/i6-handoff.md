# I6 交接说明：可恢复的离线面试主链路

## 范围与边界

I6 提供从纯文本简历输入到确定性终态结果的最小应用级主链路：

`简历/JD 文本 → 脱敏候选人画像 → 五主题面试准备 → 冻结首题 →`
`多轮面试 → 终态结果投影`

入口为 `InterviewJourneyService`。它仅承担编排职责：I4 仍是简历脱敏、解析、规划以及
`PREPARING → READY` 的唯一所有者；I5 仍是冻结 `QuestionBundle`、回答评价、正交
`DecisionPolicy`、出题租约、幂等与轮次审计记录的唯一所有者。I6 不得伪造候选人画像、计划、
题目、决策或成功结果。

本增量不包含 Web/API 控制器、PDF、语音、RAG、题库、报告生成或运行时多 Agent 编排。冻结数据集、
历史报告和 `DecisionPolicy` 不属于 I6 资产，不得为 I6 修改。

## 离线对外合同

`application/journey/InterviewJourneyCommands` 提供纯文本的创建、启动、回答提交、跳过、显式重试和
终止命令。返回的 `InterviewJourney` 包含：

- 权威的 `InterviewSession` 快照；
- 解析成功后持久化的、已脱敏候选人 `ResumeContract.Profile`；
- 派生阶段：`PREPARING`、`READY_TO_START`、`AWAITING_ANSWER`、`PROCESSING_TURN` 或终态阶段；
- 如存在则返回当前持久化工作项 ID；
- 安全的 `JourneyFailure`（仅阶段、稳定错误分类、是否可重试和工作项 ID）；
- 仅在会话终态时返回 `InterviewTerminalResult`，其中包含可直接展示的 `InterviewReview`。

终态结果是对 `InterviewEndReason`、已发布题目总数及已提交 `TopicOutcome` 的确定性只读投影。
其中的简单复盘包含结束说明、实际面试时长、计划/已覆盖主题数、主问题和追问数量、每个已覆盖主题的
定性结论、从已存在缺失点聚合出的能力复习方向，以及可展开的题目和候选人回答记录。它不发起模型调用，
不输出综合分、排名、标准答案、内部考察标准、模型原文或提示词，也不会把失败或人工终止的会话伪装为完成。

主动结束时，未收尾主题会明确标记为 `INTERRUPTED`，不产生虚构的主题结论；系统失败同理。已完成的
主题只展示已有的结构化 `TopicResult`。

## 恢复与失败语义

`current(sessionId)` 会运行既有的 `InterviewRecoveryService`，因此审计链校验、准备检查点校验和未过期的
出题租约均保持原有语义。随后它基于相同的持久化表推导 I6 视图；不存在重复的 I6 状态机或第二份状态真相。

- `lastErrorCategory` 非空的准备检查点暴露为 `PREPARATION` 失败，只能通过既有显式
  `RetryPreparation` 命令恢复。
- `lastErrorCategory` 非空的轮次检查点暴露为 `TURN` 失败，只能在既有 `RetryTurn` 规则与租约检查
  允许时恢复。
- `FAILED` 会话为终态，安全错误分类为 `SYSTEM_FAILURE`，不可重试。
- `COMPLETED` 和 `TERMINATED` 均为终态，且绝不暴露活跃工作项。

`AssessmentPlanPersistenceVerifier` 现在会将终态会话中“有意不存在当前题目”的情况视为合法。对 `READY`
和进行中会话，它仍要求并校验相应的冻结题目考察卡，从而保持 I5 的题目卡完整性边界。

## 默认离线验证基线

默认 Maven 测试仍强制 `interview.real-model.enabled=false`；I6 不读取环境变量，也没有网络路径。
`PersistentInterviewPreparationServiceTest` 新增 I6 场景，覆盖：

1. 使用脚本化替身完成从简历到五主题终态结果的全链路，包括冻结题目卡与终态投影；
2. 解析失败作为安全、可重试的检查点持久化，随后通过显式命令恢复；
3. 主动结束时保留已提问题、明确中断状态且不编造主题结果。

运行专项验证：

```powershell
mvn -q -Dtest=PersistentInterviewPreparationServiceTest test
```

运行仓库默认离线基线：

```powershell
mvn -q package
```

真实 MiMo 调用仍是独立的显式授权能力，详见
[`mimo-i5-integration.md`](../03-integration/mimo-i5-integration.md)；I6 不授权、不要求，也不假定真实模型稳定可用。

2026-08-13 已在进程内临时配置的凭据下执行一次独立 MiMo 烟雾验证：`mimo-v2.5` 成功返回 JSON，
总用量为 46 tokens。该验证只证明提供方连通性和 JSON Mode 可用，不能推翻 I5 已归档的“模型稳定性
未通过”结论，也不能替代 I6 的离线验收。

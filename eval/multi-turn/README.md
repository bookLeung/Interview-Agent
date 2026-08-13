# 多轮离线验收脚本

这三条合成脚本现为可执行的 I6 离线验收资产（`scriptVersion: 1.1`、`scriptStatus: EXECUTABLE`）。除版本和执行状态外，未改写步骤、回答、预期动作或说明；本次版本化变更的原因是为离线运行器建立可审计入口。

它们共同覆盖连续追问、难度提升、难度降低、澄清追问和跨主题切换。运行器以 scripted adapter 驱动完整 I6 命令链，并逐步校验状态推进、已发布题目的 `QuestionBundle` 冻结、确定性 `DecisionPolicy` 结果、持久化恢复及终态投影。

结构化报告为 `multi-turn-offline-report.json`，字段包含脚本和步骤结果、终态摘要、`engineeringFailures` 与 `modelEffectFindings`。前者仅代表状态、题包、恢复或终态等工程不变量失败；后者仅代表脚本期望的决策差异，不能据此宣称真实模型效果已经验收。报告不保存简历、回答正文、内部考察标准、标准答案、模型原文或提示词。

离线验证命令：

```powershell
mvn -q -Dtest=PersistentInterviewPreparationServiceTest test
```

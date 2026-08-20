# Phase 1 收尾交接（I6 多轮与本地开发者 API）

## 本次范围

Phase 1 在既有 I0–I6 离线主链路基础上，补齐可执行的多轮离线验收和最薄本地开发者 HTTP API。未修改冻结的 `cases.v1.json`、`cases.v2.json`、`DecisionPolicy`、I5 历史报告或黄金标签。

## 多轮离线验收

`eval/multi-turn/` 的 `MT-001`、`MT-002`、`MT-003` 已从模板版本化为 `1.1/EXECUTABLE`。步骤内容未改写；仅升级执行状态和 Schema 枚举，原因是让原有脚本进入可追溯的 I6 离线验收。

`MultiTurnOfflineEvaluationRunner` 使用 scripted adapter 逐条执行 I6 命令链，核验状态推进、冻结题包、确定性决策、恢复读回和终态。`MultiTurnOfflineReportWriter` 原子输出 `multi-turn-offline-report.json`，将工程约束失败放在 `engineeringFailures`，将脚本预期决策差异放在 `modelEffectFindings`；两者不得混为模型验收结论。报告不记录原始简历、回答、内部考察标准、模型原文、提示词或密钥。

## 本地开发者 API

API 基础路径为 `/api/developer/interviews`，支持创建纯文本简历/JD 面试、读取状态、开始、提交/跳过回答、准备或回合重试、主动终止和终态复盘。详细合同见 [developer-api.md](../06-api/developer-api.md)。所有写操作经过 `InterviewJourneyService`，保留冻结 `QuestionBundle`、幂等、乐观并发、租约、恢复与审计边界。

默认装配为内存 H2 与确定性 scripted adapter，只用于本地开发和自动测试：不读取密钥、不访问网络，也不代表真实模型能力验收。API 响应不暴露候选人画像、计划、能力 ID、题目考察标准、标准答案、模型原文、提示词、密钥、审计明细或原始回答。

失败和恢复语义：准备或回合检查点失败会返回安全且可重试的摘要；必须使用对应重试端点并携带当前版本、工作项和幂等键。终态 `FAILED` 不可重试；`COMPLETED`、`TERMINATED` 与 `FAILED` 才能读取终态复盘，且中止/失败不会生成未完成主题的虚构结论。

## 验证命令

```powershell
mvn -q -Dtest=PersistentInterviewPreparationServiceTest test
mvn -q -Dtest=InterviewDeveloperControllerTest test
mvn -q package
```

所有命令均为离线基线：不读取密钥且不访问网络。真实 MiMo 未在本次收尾调用，因此没有把供应商连通性或稳定性误写为验收通过。

## 本次实际结果

- `mvn -q -Dtest=PersistentInterviewPreparationServiceTest#multiTurnExecutableScriptsRunThroughI6WithAuditableOfflineReport test`：通过。三条脚本的工程约束失败和模型效果差异均为空。
- `mvn -q -Dtest=InterviewDeveloperControllerTest test`：通过。
- `mvn -q -DskipTests package`：通过，生成 `target/interview-agent-0.1.0-SNAPSHOT.jar`。
- `mvn -q package`：通过。默认离线基线本轮产生 36 份当前 Surefire 报告，均为 `Failures: 0, Errors: 0`；真实模型 profile 的历史报告不计入该默认离线基线。

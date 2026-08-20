# 本地开发者 HTTP API

本接口仅用于本地开发验证，不包含 Web 页面、鉴权、账号、PDF、语音、RAG、题库或运行时多 Agent 编排。所有写操作都只调用 `InterviewJourneyService`，因此仍受既有的冻结 `QuestionBundle`、乐观并发、出题租约、幂等记录、恢复校验和审计链约束。

## 调用约定

基础路径为 `/api/developer/interviews`。所有写操作都必须传递 `Idempotency-Key` 请求头（1 至 64 个字符）；除创建外，命令体都必须传递当前的 `expectedSessionVersion`。版本过期或同一幂等键对应不同输入时返回 `409 COMMAND_CONFLICT`。仍持有有效出题租约时返回 `409 PROCESSING_BUSY`，其中 `retryable=true`。

| 操作 | 方法与路径 | 请求体 |
| --- | --- | --- |
| 创建 | `POST /` | `resumeText`、可选 `jdText` |
| 当前状态 | `GET /{sessionId}` | 无 |
| 开始 | `POST /{sessionId}/start` | `expectedSessionVersion` |
| 提交回答 | `POST /{sessionId}/answers` | `expectedSessionVersion`、`questionId`、`answerId`、`answerText` |
| 跳过题目 | `POST /{sessionId}/skips` | `expectedSessionVersion`、`questionId`、`answerId` |
| 重试准备步骤 | `POST /{sessionId}/retries/preparation` | `expectedSessionVersion`、`workId` |
| 重试回合步骤 | `POST /{sessionId}/retries/turn` | `expectedSessionVersion`、`workId` |
| 主动终止 | `POST /{sessionId}/terminate` | `expectedSessionVersion` |
| 读取终态复盘 | `GET /{sessionId}/terminal-review` | 无 |

创建时由服务端基于 `Idempotency-Key` 稳定生成 `local-` 前缀的会话 ID；同键同请求会重放既有场次，同键但不同请求体由既有幂等指纹校验拒绝。状态响应只包含会话 ID、版本、派生阶段、题目总数、当前可见题目、可重试失败摘要和是否终态；不会返回简历画像、面试计划、能力目录、题目考察标准、题目来源、模型输出、提示词、密钥或审计明细。

终态复盘仅在 `COMPLETED`、`TERMINATED` 或 `FAILED` 后可读取；非终态返回 `409 TERMINAL_REVIEW_UNAVAILABLE`。复盘不返回候选人原始回答、能力 ID、内部考察标准或标准答案。主动终止与系统失败不会伪造未完成主题的结论。

## 验证

API 控制器测试不读取密钥、不访问网络：

```powershell
mvn -q -Dtest=InterviewDeveloperControllerTest test
```

完整离线基线：

```powershell
mvn -q package
```

# Phase 2 普通用户 API

基础路径：`/api/interviews`。MVP 使用服务端固定测试用户，不接受客户端传入 `candidateId`。

## 通用约定

- 所有写操作使用 `Idempotency-Key`，最长 64 字符。
- 除创建和删除外，写操作体都携带当前 `expectedSessionVersion`。
- `409 STATE_CHANGED` 表示客户端应重新读取当前状态。
- 响应不包含结构化简历、完整计划、难度、能力 ID、评价、决策、标准答案、提示词或模型原文。

## 端点

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/active` | 恢复当前活动场次；无活动场次返回 `204` |
| `POST` | `/` | multipart 创建，`resumeFile` 与 `resumeText` 二选一，`jdText` 可选 |
| `GET` | `/{id}` | 读取本人场次的最新后端状态 |
| `POST` | `/{id}/start` | 开始已准备场次 |
| `POST` | `/{id}/answers` | 提交最多 4000 字回答 |
| `POST` | `/{id}/skips` | 跳过当前问题 |
| `POST` | `/{id}/retries/preparation` | 重试准备检查点 |
| `POST` | `/{id}/retries/turn` | 重试回合检查点 |
| `POST` | `/{id}/terminate` | 主动结束 |
| `GET` | `/{id}/review` | 读取终态简单复盘，不调用模型 |
| `DELETE` | `/{id}` | 级联删除本场全部关联数据 |

## 状态响应

```json
{
  "interviewId": "interview-...",
  "version": 3,
  "phase": "AWAITING_ANSWER",
  "topicIndex": 1,
  "topicCount": 5,
  "answeredQuestionCount": 0,
  "currentQuestion": {
    "questionId": "question-...",
    "text": "请介绍……"
  },
  "failure": null,
  "terminal": false
}
```

准备或回合失败时，`failure` 只提供安全提示、阶段、是否可重试和 `workId`。失败不会推进面试游标。

## PDF 约束

- 只支持文字型 PDF，不支持 OCR。
- 最大 5 MiB、50 页、提取后 20,000 字符。
- 原始字节只在请求内处理，不落盘；空白、加密、损坏或图片型 PDF 会提示改用文本入口。

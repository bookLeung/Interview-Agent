# I1 确定性面试内核

本文记录 `phase-1-engineering-design.md` 中 I1 的实现结果，不新增产品行为。

## 实现边界

- `InterviewEngine` 是唯一创建新问题快照和推进领域状态的组件。
- 输入为已校验的固定 5 主题计划、Scripted 评价/建议和问题；不调用网络。
- 会话使用不可变 `InterviewSession`。校验、模型输出或问题生成失败时不会修改原快照。
- `ANSWER_ACCEPTED` 保存不可变答案；只有评价、裁决和下一题全部合法后才返回已提交的新快照。
- 跳过由应用直接构造 `SKIPPED` 评价并强制 `SWITCH_TOPIC`，不调用评价模型。
- 已接收的回答不能通过主动结束取消；主动结束只允许在 `AWAITING_ANSWER`。
- `FAILED` 转换入口命名为 `markFailedAfterRetryExhaustion`；I2 才负责持久化和校验 DEC-05 的实际尝试次数。

## 确定性规则

`DecisionPolicy` 按设计顺序处理全场 12 问、每主题 2 次追问、末主题、明确不会、连续偏题和低置信度保护。任何动态追问前都要求：

```text
剩余全场问题名额 > 未开始主题数
```

否则强制切题，为每个未开始主题保留一个主问题。`DEEPEN` 和 `SIMPLIFY` 每次最多移动一级；同主题只能简化一次。

`TopicResultProjector` 使用已确认评价聚合主题结果，冲突优先级保持：

```text
UNABLE_TO_ASSESS > UNANSWERED > NEEDS_IMPROVEMENT > STRONG > INCOMPLETE
```

## I1 未实现

- H2、事务、幂等记录、工作项检查点、审查事件落库和重启恢复（I2）。
- 百炼适配器、网络重试和真实模型（I3+）。
- 简历真实解析和计划生成（I4）。
- PDF、正式 Web、语音、题库/RAG、完整报告和多 Agent 编排。

## 验证

I1 测试覆盖五动作正常路径、建议覆盖、状态转换、难度边界、主题/全场问题上限、跳过、终态只读、失败不推进，以及 200 个固定种子的随机命令序列不变量。

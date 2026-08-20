# I0 领域与合同基线

本文件是 `phase-1-engineering-design.md` 的实现索引，不新增或修改产品行为。

## 包边界

| 包 | I0 边界 |
| --- | --- |
| `domain` | 会话、轮次、动作、难度、回答评价和主题结果词汇 |
| `model.contract.v1` | 五类能力的 Java 类型、版本信封和跨对象引用校验 |
| `model.port` | 供应商无关端口；评价与建议一次物理调用、两个逻辑结构 |
| `capability` | Java 后端校招能力树加载、树结构与引用校验 |
| `audit` | 原因代码、事件类型和版本化事件信封 |
| `adapter.scripted` / `adapter.model` | Mock 与真实模型适配边界；I0 不实现适配器 |
| `evaluation` | 离线评测资产校验；不参与在线状态推进 |

## 冻结词汇

- 场次：`PREPARING`、`READY`、`IN_PROGRESS`、`COMPLETED`、`TERMINATED`、`FAILED`。
- 轮次：`AWAITING_ANSWER`、`ANSWER_ACCEPTED`、`RESOLVED`。
- 动作：`CLARIFY`、`FOLLOW_UP`、`DEEPEN`、`SIMPLIFY`、`SWITCH_TOPIC`。
- 难度：`BASIC`、`INTERMEDIATE`、`ADVANCED`。
- 回答状态：`NORMAL`、`PARTIAL`、`DO_NOT_KNOW`、`OFF_TOPIC`、`SKIPPED`。
- 主题结果：`STRONG`（掌握较好）、`INCOMPLETE`（回答不完整）、`NEEDS_IMPROVEMENT`（需要加强）、`UNANSWERED`（未回答）、`UNABLE_TO_ASSESS`（无法评估）。

原因代码和事件类型以 `ReasonCode`、`AuditEventType` 以及 `audit-event.schema.json` 为准。所有合同拒绝未知枚举和多余字段；字符串/数组有上限；跨对象 ID、能力 ID、父节点与证据区间由确定性校验器补足。

## 版本化资产

- 合同：`src/main/resources/contracts/v1/`
- 能力树：`src/main/resources/capabilities/java-backend-campus-v1.yaml`
- Scripted Mock：`fixtures/`
- 单轮评测：`eval/single-turn/`，25 条，状态 `DRAFT`
- 多轮脚本：`eval/multi-turn/`，3 条，状态 `DRAFT`

默认测试只使用本地文件，不读取百炼 API Key，不发起真实模型或业务网络调用。

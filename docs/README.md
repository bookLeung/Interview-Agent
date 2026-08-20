# 文档导航

文档按“为什么做 → 怎么设计 → 如何实现 → 如何接入与验证 → 当前交接状态”的顺序分层。各目录中的文件名保留原有 I0–I6 与版本标识，便于追溯。

## 快速入口

- [Phase 2 最终交接](05-handoff/phase-2-handoff.md)：文字版 MVP 的交付范围、运行方式与验证结果。
- [Phase 2 工程设计](01-design/phase-2-engineering-design.md)：用户链路、PDF、持久化、隐私与验收矩阵。
- [普通用户 HTTP API](06-api/user-api.md)：Web 与普通用户调用所需接口合同。
- [Phase 1 收尾交接](05-handoff/phase-1-handoff.md)：阶段 1 当前验收结果、离线边界与本地 API。
- [本地开发者 HTTP API](06-api/developer-api.md)：本地联调所需接口合同。
- [阶段 1 工程设计](01-design/phase-1-engineering-design.md)：整体架构、约束与设计决策。

## 目录说明

| 目录 | 内容 | 适用场景 |
| --- | --- | --- |
| [`00-product/`](00-product/) | 产品需求与决策记录 | 了解目标、范围和已确认取舍 |
| [`01-design/`](01-design/) | 工程设计、题目设计与决策语义 | 进行方案设计或理解领域规则 |
| [`02-implementation/`](02-implementation/) | I0–I4 增量实现记录 | 追溯主链路的实现演进 |
| [`03-integration/`](03-integration/) | 百炼与 MiMo 接入基线 | 配置或维护模型供应商接入 |
| [`04-evaluation/`](04-evaluation/) | 真实模型评测与偏差分析 | 执行或复核模型效果评测 |
| [`05-handoff/`](05-handoff/) | I5、I6、Phase 1 与 Phase 2 交接 | 接续阶段性开发或验收 |
| [`06-api/`](06-api/) | 普通用户与开发者 API 合同 | 页面调用、本地调用与接口联调 |

## 阅读路径

首次了解项目：产品 → Phase 2 工程设计 → Phase 2 最终交接。

继续开发主链路：工程设计 → 对应的 I0–I4 实现记录 → I6 交接说明 → 本地开发者 API。

开展真实模型评测：I5 交接说明 → 模型接入基线 → 评测文档；仅在满足其中的冻结与授权条件后执行付费调用。

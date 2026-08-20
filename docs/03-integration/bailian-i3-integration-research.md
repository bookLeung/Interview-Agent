# I3 阿里云百炼接入调研与工程基线

| 属性 | 内容 |
| --- | --- |
| 调研日期 | 2026-07-17 |
| 适用范围 | 阶段 1，迭代 I3“模型结构化输出管线” |
| 供应商 | 阿里云百炼 |
| 资料范围 | 阿里云百炼官方文档、OpenAI Java 官方 SDK |
| 非目标 | 不实现业务代码，不引入 Spring AI Alibaba、DashScope 原生 SDK 或第二模型供应商 |

## 1. 推荐结论

I3 冻结以下接入基线：

- 使用百炼的 OpenAI 兼容 Chat Completions 接口。
- Java 客户端使用 `com.openai:openai-java`，固定经过项目验证的精确版本；百炼文档建议版本不低于 3.5.0。
- 基线模型使用固定快照 `qwen3.7-plus-2026-05-26`，不使用会自动升级的 `qwen3.7-plus` 别名。
- 显式设置非思考模式，避免保存或依赖思维链，并降低响应延迟和结构波动。
- 结构化任务启用 JSON Mode：`response_format.type=json_object`；提示词中必须包含“JSON”并明确项目 Schema。
- 百炼当前 JSON Mode 只保证返回 JSON 对象，不替代应用侧 JSON Schema 和领域校验。
- 默认地域为华北 2（北京），使用业务空间专属 OpenAI 兼容 Base URL。
- API Key 只从环境变量或密钥管理注入，不进入仓库、样例配置、日志或审查事件。
- SDK 内建重试关闭，由项目适配器统一执行最多一次自动重试，遵守 PRD 的整体操作截止时间。

该选择在能力、成本、中文技术语义和可复现评测之间较均衡。固定快照尤其重要：I5 会对同一模型和提示版本运行 25 条用例、每条 3 次，浮动别名升级会破坏前后报告的可比性。

## 2. 接入形态

### 2.1 协议与地址

默认配置：

| 配置 | 值 |
| --- | --- |
| 协议 | OpenAI-compatible Chat Completions |
| 地域 | `cn-beijing` |
| Base URL | `https://{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1` |
| API 路径 | `/chat/completions` |
| API Key 环境变量 | `DASHSCOPE_API_KEY` |
| Workspace ID 配置 | `BAILIAN_WORKSPACE_ID` 或由部署配置注入 |
| 模型 | `qwen3.7-plus-2026-05-26` |

地域、API Key 和 Base URL 必须匹配。若未来选择新加坡等地域，必须整体替换地域、业务空间、API Key 和 Base URL，不能混用。

业务空间专属域名是百炼当前推荐的生产接入方式，具有业务空间级隔离。阶段 1 不使用 Coding Plan 或 Token Plan 的专属 Key；官方明确这类套餐用于编程工具，不用于自定义后端服务。

### 2.2 Java 适配器边界

新增供应商适配器 `BailianOpenAiModelGateway`，但领域层和应用层不得依赖 `com.openai.*` 类型。

适配器负责：

- 将项目 `ModelRequest` 映射为 Chat Completion 请求。
- 注入 Base URL、API Key、模型快照、提示版本和模型配置版本。
- 将响应映射为项目 `ModelResponse` 和 `ModelInvocationMetadata`。
- 解析 JSON、执行 Schema 校验、分类供应商错误并实施受控重试。
- 提取响应 `id`、实际模型、`finish_reason` 和 token usage。

适配器不负责：

- 选择最终动态动作。
- 更新场次快照、主题、问题或计数器。
- 把供应商原始响应直接暴露给开发者 API。
- 在 SDK、HTTP Client 和业务层分别配置重试。

默认测试 profile 只装配 Scripted Mock。真实适配器仅在显式 `real-bailian` profile 且配置完整时装配；标准 `test` 不读取 Key、不联网。

## 3. 模型调用拆分

保持阶段 1 总设计中的职责边界：

1. 简历解析：一次独立结构化调用。
2. 计划生成：一次独立结构化调用。
3. 回答评价 + 动作建议：一次复合 JSON 调用，输出 `evaluation` 和 `suggestion` 两个独立子结构。
4. 确定性 `DecisionPolicy` 在本地裁决最终动作。
5. 问题生成：在最终动作确定后进行第二次调用。

不能把回答评价、最终动作裁决和问题生成合并为一次模型调用。否则模型可能按自己的建议生成问题，而该建议随后又被确定性规则覆盖，导致问题与最终动作不一致。

## 4. 结构化输出策略

### 4.1 请求基线

结构化能力调用使用：

- `enable_thinking=false`。
- `response_format={"type":"json_object"}`。
- System 或 User Message 明确包含“JSON”关键词。
- 提示中嵌入当前 `contractVersion` 对应的字段、枚举、必填性和长度要求。
- 使用版本化的低随机性配置；首个基线建议 `temperature=0.2`，不同时设置 `top_p`。
- `max_completion_tokens` 按职责分别配置，避免输出无限增长；不使用即将废弃的 `max_tokens`。

低随机性用于提高结构与动作稳定性，不代表真实模型评测只运行一次。I5 仍需按 PRD 每条运行 3 次。

### 4.2 响应处理顺序

1. `finish_reason` 必须为 `stop`；`length` 视为不完整结果。
2. 内容必须能解析为单个 JSON 对象。
3. 使用项目 Schema 校验字段、类型、必填项、枚举和长度。
4. 使用领域校验检查引用、交叉字段和业务不变量。
5. 校验失败时，如果本次操作尚未使用自动重试且剩余截止时间足够，可进行一次结构修复重试。
6. 再次失败返回 `INVALID_MODEL_OUTPUT`，不提交面试业务状态。

不能因为 OpenAI Java SDK 暴露了 JSON Schema 相关类型，就假设百炼兼容端支持 `response_format.type=json_schema`。当前百炼官方文档公开的是 `text` 与 `json_object`；项目 Schema 必须由应用自己执行。

## 5. 截止时间、重试和错误分类

### 5.1 截止时间

使用应用层整体截止时间，而不是给每个模型调用一份完整超时：

- 简历解析 + 计划生成：整体 60 秒失败时间，目标 30 秒。
- 回答评价 + 决策 + 问题生成：整体 30 秒失败时间，目标 15 秒。
- 每次模型调用从当前操作剩余时间中取得子预算，并为后续本地校验、提交和可能的第二次模型调用保留时间。
- 到达整体截止时间立即失败，不因为 SDK 内部重试继续等待。

SDK 自动重试设为 0。项目适配器在同一 `TurnWork` 内最多执行一次自动重试；之后只能按已确认规则由开发者显式重试，不能叠加 SDK、HTTP Client 和业务三层重试。

### 5.2 错误映射

| 供应商/传输结果 | 项目错误 | 是否允许占用唯一一次自动重试 |
| --- | --- | --- |
| 网络断开、连接/读取超时 | `MODEL_NETWORK_ERROR` / `MODEL_TIMEOUT` | 是，前提是剩余截止时间足够 |
| 429 `Throttling`、`RateQuota`、突发限流 | `MODEL_RATE_LIMITED` | 是，采用带抖动退避且不超过截止时间 |
| 429 未购买、欠费、额度不可用 | `MODEL_ACCOUNT_ERROR` | 否 |
| 500、503、模型暂不可用 | `MODEL_PROVIDER_UNAVAILABLE` | 是 |
| 400 参数错误 | `MODEL_REQUEST_INVALID` | 否，修正应用配置或请求 |
| 401、403、Workspace 无权限/地域不匹配 | `MODEL_AUTH_OR_CONFIG_ERROR` | 否 |
| `finish_reason=length` | `MODEL_OUTPUT_TRUNCATED` | 可作为结构修复重试原因 |
| 非法 JSON、Schema 或领域校验失败 | `INVALID_MODEL_OUTPUT` | 可进行一次结构修复重试 |

同一次操作无论遇到传输失败还是结构失败，总共只允许一次自动重试。对 429 的退避不能使操作越过 30/60 秒整体截止时间。

## 6. 审查与隐私

每次模型尝试记录：

- 供应商 `BAILIAN`、地域、Base URL 配置版本。
- 请求的模型快照、模型配置版本、提示版本和 Schema/合同版本。
- 百炼兼容响应 `id`、实际模型、`finish_reason`。
- `prompt_tokens`、`completion_tokens`、`total_tokens`。
- 开始/结束时间、耗时、尝试序号、HTTP 状态、供应商错误码和项目错误类别。
- 输入/输出业务对象引用和脱敏摘要。

不记录：

- API Key、Authorization Header、完整 prompt。
- 完整简历、完整回答或完整原始模型响应。
- 模型思维链或 `reasoning_content`。

百炼官方说明不会把客户数据用于模型训练，传输/构建过程数据使用 AES-256 加密；同时基于法律法规要求会存储模型与应用调用数据。因此真实模型调用前仍要执行项目自己的 PII 脱敏、最小上下文发送和数据保留控制，并在正式接入前确认百炼服务协议中的数据处理条款。

默认选择北京地域意味着中国内地服务部署范围。若存在数据不能进入中国内地或其他驻留要求，需要在 I3 开始前改选对应地域，而不是只替换 URL。

## 7. I3 完成条件

I3 完成不是“真实模型回答过一次”，而是以下条件同时满足：

1. `BailianOpenAiModelGateway` 只存在于适配器层，领域层无供应商 SDK 类型。
2. 合法 JSON 可映射为项目合同；非法、截断、未知枚举和引用错误全部被拒绝。
3. 评价和建议一次返回但分别校验；最终动作仍可覆盖模型建议。
4. 问题生成只读取最终动作，不读取未采纳建议作为控制指令。
5. 400/401 等不可重试错误不会重试；可恢复错误最多自动重试一次。
6. 整体操作截止时间、失败不推进和完整审查记录通过 Mock/Fake HTTP 测试。
7. 默认测试命令不需要百炼 Key，也不联网。
8. 使用一条脱敏烟雾用例验证真实百炼配置、响应元数据和 JSON Mode；效果阈值留给 I5。

## 8. OPEN-03 执行信息

> 2026-07-19 更新：用户已在本地取得北京地域业务空间 ID、业务空间专属 API Host 和 API Key，并确认中国内地部署范围及百炼数据处理条款；I3 烟雾测试与后续初始评测的合计预算上限为人民币 5 元。仓库不记录具体值。

> 2026-07-20 验证：业务空间补充固定模型权限后，真实烟雾测试通过；供应商、地域和模型分别为 `BAILIAN`、`cn-beijing`、`qwen3.7-plus-2026-05-26`，成功请求共 56 token。首次未授权请求返回 403 且没有自动重试，符合错误分类基线。

技术方案已经确定，以下为账号或运行参数，不改变架构：

- 北京地域 `WorkspaceId`、专属 API Host 及同地域按量付费 API Key 已具备；Key 不通过聊天或提交文件传递。
- 中国内地部署范围和百炼数据处理条款已确认。
- I3 只运行一条、一次、最多 64 个输出 token 的烟雾请求；不在 I3 启动 I5 的 25×3 效果评测。
- 进入 I5 前仍需查询账号对 `qwen3.7-plus-2026-05-26` 的 RPM/TPM 限额，并在人民币 5 元合计预算的剩余额度内单独设计执行批次。
- I5 初始真实评测并发建议设为 2；如账号限流更低则降低，不为阶段 1 申请专用推理资源。
- I5 为单人项目评测：Codex 协助准备、执行、统计和初步归因，用户确认黄金集、争议项、标准变更和最终验收。

## 9. 官方资料

- [安装百炼 SDK](https://help.aliyun.com/zh/model-studio/install-sdk)
- [文本生成与 Java OpenAI SDK 示例](https://help.aliyun.com/zh/model-studio/text-generation)
- [OpenAI 兼容 Chat API](https://help.aliyun.com/zh/model-studio/qwen-api-via-openai-chat-completions)
- [结构化输出（JSON Mode）](https://help.aliyun.com/zh/model-studio/qwen-structured-output)
- [模型价格与固定快照](https://help.aliyun.com/zh/model-studio/model-pricing)
- [Base URL 总览](https://help.aliyun.com/zh/model-studio/base-url)
- [地域、服务部署范围与业务空间专属域名](https://help.aliyun.com/zh/model-studio/regions/)
- [获取 API Key](https://help.aliyun.com/zh/model-studio/get-api-key)
- [百炼错误码](https://help.aliyun.com/zh/model-studio/error-code/)
- [合规资质与隐私说明](https://help.aliyun.com/zh/model-studio/privacy-notice)
- [OpenAI Java SDK](https://github.com/openai/openai-java)

# 题目考察卡与冻结 Question Bundle

| 属性 | 值 |
| --- | --- |
| 版本 | `1.0` |
| 状态 | `IMPLEMENTED` |
| 实现日期 | `2026-08-02` |
| 适用范围 | 首题准备、动态问题生成、回答评价、恢复和 I5 v2 |

## 核心规则

一个可展示的问题必须来自同一份不可拆分的 `QuestionBundle`：

- `InterviewQuestion`：候选人可见的问题；
- `QuestionAssessmentPlan`：仅 evaluator 可见的冻结考察卡；
- 后端签发的 bundle/plan/criterion ID、`issuerWorkId`、来源类型/来源引用、策略版本、
  计划版本、冻结时间、问题指纹和 canonical JSON SHA-256。

模型只能返回题目和考察卡草稿。每个考察项只可选择受控的 `SafeFocusDimension` 枚举，
不能编写自由文本追问提示，也不能生成 capability/criterion ID。草稿通过题型、主题、难度、
重复指纹、考察项完整性，以及整张 required plan 内 `focusDimension` 全局唯一性校验后，才由后端
注入内部 `capabilityRef`、签发并以 insert-only 方式保存。required criterion 超过十个受控关注面时
直接拒绝。题目展示后不存在更新接口；回答不能补造或修改考察卡。

准备链路在 `READY` 事务提交前，通过唯一的 `InitialQuestionBundleService` 依据第一主题生成并冻结首题 bundle。候选人首题只使用安全的 topic title，不拼接 capability catalog name 或 objective；每个 capability 仍有内部 required criterion。难度会改变题干和深度项，宽泛 objective 不再被直接当成唯一评分点。`Start` 命令不接收外部首题，只能加载、验 hash 并展示已经冻结的首题。固定 fixture 和离线准备使用受信的系统模板来源；模型生成路径使用 `MODEL_DRAFT_VALIDATED`，二者都经过相同的签发与完整性校验。

## 信息隔离

- evaluator 输入包含完整 required criteria 和 optional depth points；
- question generator 的合同只获得候选人已经看到的冻结当前原题、已经展示的历史原题、
  `questionPurpose`、可选 `SafeFocusDimension` 和确定性的主题/难度指令；不获得 topic objective、
  capability catalog name/ref、criterion、missing point、evaluation 的正文或 ID，也不获得离线黄金字段；
- 当前原题在请求中必须原样且只出现一次，历史题不能用摘要替代；
- `CLARIFY_MEANING` 的 `SafeFocusDimension` 必须为空；`FILL_REQUIRED_GAP` 才携带冻结 required
  criterion 对应的受控关注面，因此“问清楚原话”和“补关键点”不会混用；
- 会话快照和候选人响应不暴露 plan 正文；审计事件只记录 question/plan 引用、hash、required/optional 数量、origin 和版本，不记录 criterion 正文；
- 模型请求和原始响应仍不进入普通日志或审计事件。

`requiredCriteria` 是完整性的必要范围。`missingRequiredPoint.requirementRef` 必须解析到其中一个冻结 criterion。`optionalDepthPoints` 只帮助判断额外深度，缺失不能降低完整度，也不能产生 `FILL_REQUIRED_GAP`。

离线黄金字段 `expectedMissingPoints` 只存在于 `eval/single-turn/cases.v2.json` 与评测类型中，不进入任何生产合同或提示词。
v2 冻结考察项使用 `safeFocusDimension` 枚举，不再保存旧的自由文本 `safeFollowUpCue`。

## 持久化策略、Legacy 与恢复

快照显式保存 `plan_required` 与 `assessment_policy_version`。新会话只能使用
`plan_required=true / FROZEN_PLAN_V1`；只有迁移代码显式调用 legacy 入口时，才可建立
`plan_required=false / LEGACY_UNPLANNED_V0`。系统绝不再根据 bundle 是否存在猜测 legacy。
因此，新会话缺 bundle 会立即产生 `StateIntegrityException` 和完整性事故；仅明确的历史题可使用
`AssessmentMode.LEGACY_UNPLANNED`，且不能生成 missing required point、不能决策为
`FILL_REQUIRED_GAP`，也不会回填考察卡。

恢复时会校验策略元数据、bundle 行记录 hash、canonical SHA、题目指纹、question/plan 绑定关系和冻结时间。`QUESTION_GENERATED` checkpoint 必须存在对应的完整 bundle，否则按状态完整性错误拒绝恢复。

动态问题生成先以数据库 CAS 把 `TurnWork` 从 `DECIDED` 认领为
`QUESTION_GENERATING`，并持有 `generation_owner + generation_lease_until + generation_epoch` 租约。
未过期租约不能被其他实例抢占；等待超过本次操作预算时返回可重试的 busy，且不记为处理失败。
租约过期后可用旧 epoch CAS 接管，保存 bundle 和 checkpoint 时再次校验 owner + epoch，旧 owner
即使晚返回也不能提交或释放新 owner 的结果。`question_bundle(session_id, issuer_work_id)` 保证最终
只有一个动态 bundle 被提交。正常并发只调用一次 provider；崩溃接管只能保证一次提交，若模型
供应商不支持幂等键，不能承诺物理调用也恰好一次。恢复服务会释放已过期的遗留生成租约。

残余 P2：租约截止时间目前由服务实例的 `Clock` 计算并写入数据库，而不是由数据库时钟产生。
多主机部署必须保持时钟同步；若未来无法保证，应改为数据库时间或带容差的租约判断，避免时钟偏差
导致过早接管或延迟恢复。该风险不影响 owner + epoch fencing 的“一次提交”保证。

## 合同边界

- `TurnProcessingGateway.evaluate` 强制携带 `QuestionAssessmentPlan`；
- `TurnProcessingGateway.generateQuestion` 强制携带 `SafeFollowUpCue`；
- v1 历史评测适配器已随旧评测运行器删除；冻结资产仅保留为只读证据，不再提供可执行的 v1 评测路径；
- `QuestionBundleDraft` 和 `GeneratedQuestionResult` 禁止只带 question 的半 bundle；
- v2 evaluation input 在模型调用前执行真实 JSON Schema 校验：`FROZEN_PLAN` 必须有可解析 required refs/points，`LEGACY_UNPLANNED` 的 required/optional 列表必须为空。

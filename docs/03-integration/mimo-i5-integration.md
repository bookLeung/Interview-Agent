# Xiaomi MiMo I5 v2 integration

## Status and boundary

MiMo is the second real-model provider. Its adapter is isolated in `adapter/model/mimo` and
implements only the provider-neutral `ModelGateway`; no Xiaomi or OpenAI SDK type crosses that
boundary. It does not alter the domain, decision policy, frozen `cases.v2.json`, historical
reports, or any Bailian class/script.

The configured model is `mimo-v2.5`. Xiaomi documents a stable model ID but does not publish
an immutable dated snapshot ID; the auditable local configuration version is therefore
`mimo-v2.5-json-nonthinking-v1`. Each request uses the OpenAI-compatible Chat Completions
endpoint, JSON Mode, and `thinking: {"type":"disabled"}`. The adapter makes exactly one physical
request and disables SDK retries; upper layers retain retry control.

## Official sources

- [First API call: key and base URL](https://mimo.mi.com/docs/en-US/quick-start/summary/first-api-call)
- [OpenAI-compatible Chat Completions API and usage fields](https://mimo.mi.com/docs/en-US/api/chat/openai-api)
- [Structured Output / JSON Mode](https://mimo.mi.com/docs/en-US/quick-start/usage-guide/text-generation/structured-output)
- [Error codes](https://mimo.mi.com/docs/en-US/api/guidance/error-codes)
- [Rate limits](https://mimo.mi.com/docs/en-US/api/guidance/rate-limit)
- [Timeout and integration FAQ](https://mimo.mi.com/docs/en-US/quick-start/faq/api-integration)
- [Pay-as-you-go pricing](https://mimo.mi.com/docs/en-US/price/pay-as-you-go)

MiMo accepts `Authorization: Bearer` authentication at
`https://api.xiaomimimo.com/v1`; Token Plan keys must instead use
`https://token-plan-cn.xiaomimimo.com/v1`. The adapter captures only a provider error code,
HTTP status and token counters (`prompt_tokens`, `completion_tokens`, `total_tokens`), never the
key or raw provider error body.

## Configuration and smoke test

`MIMO_API_KEY` is required. `MIMO_API_BASE_URL` is optional and defaults to the pay-as-you-go
endpoint above; it is restricted to the two official HTTPS v1 endpoints. Never put either in
source, Maven arguments or reports.

```powershell
.\scripts\run-mimo-smoke.ps1
```

The explicit `real-mimo-smoke` profile sends one request only, with at most 64 output tokens.
Use a separate MiMo budget from Bailian. The MiMo I5 budget wrapper is USD-only and uses the
official published `mimo-v2.5` pay-as-you-go rates; it does not share Bailian's CNY ledger,
pricing, free quota or hard cap.

## I5 v2 formal-run reservation

`scripts/run-i5-mimo-eval.ps1` is an explicit authorization/budget/frozen-dataset preflight and
75-call launcher. It requires `-AuthorizeFormal75Runs`, an explicit USD ceiling (default and
maximum `1.00`) and process environment credentials. It never starts the 25 x 3 run without that
authorization switch.

For a real smoke, a sensible ceiling is one request with no more than 4,000 input tokens and 64
output tokens (well below the documented 256-output-token example ceiling). For a formal run,
approve a fresh MiMo-only USD cap after reviewing current official pricing and rate limits.

## Follow-ups from the 2026-08-12 MiMo v2.5 run

The completed run `i5-mimo-20260812-034247` is evidence, not an acceptance. Do not overwrite or
merge it with prior incomplete MiMo Pro reports.

- [x] Permit the documented MiMo-only 10 CNY conservative envelope in the v2 report schema.
  The USD checkpoint remains authoritative; a provider/currency-aware v3 report remains a future
  compatibility improvement.
- [x] Add safe structural-failure diagnostics: validation stage and stable rule identifier, but
  never raw model content, prompts, candidate data, HTTP bodies, or credentials. This is needed
  to explain the six aggregated `CONTRACT_RULE` failures before any real rerun.
- [x] Add an immutable prompt/config fingerprint to future reports, including JSON Mode,
  thinking-disabled, temperature and timeout, so runs are comparable without recording prompts.
- [ ] Review the semantic distinction between `CLARIFY_MEANING` and `FILL_REQUIRED_GAP` on the
  frozen cases before changing prompts or acceptance criteria. Preserve the frozen dataset and
  deterministic decision policy until that review has an explicit decision record.
- [x] Resolve the `ST2-021` facts-to-decision drift: a clear, relevant or partly relevant answer
  with an identified required-point gap may now enter `FILL_REQUIRED_GAP` when correctness is
  `UNKNOWN`; `INCORRECT` remains ineligible. The frozen facts now derive all frozen decisions in
  the offline consistency test.
- [x] Add `DIAGNOSTIC_EVALUATION_ONLY`: it evaluates facts and deterministic decisions without
  generating a next question, uses a 60-second evaluation deadline, and records `failureStage`
  so evaluator and question-generation failures are not conflated.

## 当前 v3 基线与后续交接（2026-08-12）

### 已完成的运行证据

历史正式运行 `i5-mimo-20260812-034247` 为 25×3 的 `v2` 提示基线：75/75 完成、66/75 结构成功，
仅作为证据，不是验收结论。其后新增的诊断报告均为独立审计记录，绝不能相互合并、不能与正式 75 次
指标混算：

| 报告目录 | 模式 / 提示版本 | 关键结果 |
|---|---|---|
| `i5-mimo-diagnostic-20260812-081949` | 19 条全链路诊断 / v2 | 10/19 结构成功；5 次超时、4 次无效输出，主要受题目生成和共享 30 秒期限影响。 |
| `i5-mimo-evaluation-only-20260812-084359` | 19 条仅 evaluator / v2 | 18/19 结构成功、事实 74.75%、决策 9/18；无 evaluator 超时，唯一失败为 `ANSWER_EVALUATOR: INVALID_MODEL_OUTPUT:EVAL_BLOCKING_FACTS`。 |
| `i5-mimo-evaluation-only-20260812-141337` | 19 条仅 evaluator / v3 | 19/19 结构成功、事实 79.43%、决策 11/19；`coverageAssessment` 由 27.78% 提升至 68.42%，`completeness` 由 50.00% 提升至 63.16%。 |

所有新 invocation 都保存安全的 `promptSha256`、JSON Mode、thinking-disabled、temperature 和实际
request timeout；不保存 prompt、模型原文、候选人内容、HTTP body 或密钥。MiMo 适配器与报告中的
请求/实际模型均为严格的 `mimo-v2.5`；本项目不存在 `mimo-v2.5-pro` 配置或调用证据。

### 已确认的语义与最终归档

用户已人工确认冻结集内 `ST2-001`、`ST2-018`、`ST2-022` 的 `CLARIFY_MEANING` 语义无误。
这三条的冻结事实是 `AMBIGUOUS + BLOCKING clarification + UNKNOWN correctness/completeness`；模型
v3 仍把它们当作清晰但有必填缺口的 `FILL_REQUIRED_GAP`。因此这是 evaluator clarification prompt
缺陷，不是冻结标签或 `DecisionPolicy` 问题。

在此基础上，已执行最后一次完整正式运行
[`i5-mimo-20260812-152837`](../../eval/reports/v2/i5-mimo-20260812-152837/)，使用
`answer-evaluation-frozen-plan-v3` 与 `question-current-question-generation-v7`：75/75 完成，
63/75（84.00%）结构成功，事实字段准确率 80.09%，确定性决策命中率 63.49%，硬规则为 100%，
估算成本 USD 0.101629。12 次结构失败中，10 次在问题生成器，2 次为
`ANSWER_EVALUATOR: INVALID_MODEL_OUTPUT:EVAL_BLOCKING_FACTS`。

该结果低于冻结的结构与决策门槛，也低于此前 MiMo 全量基线的 88% 结构成功率。仓库所有者决定
不再进行 v4 提示调整、额外付费复测或语义验收；I5 归档为“工程完成、模型效果未通过”。
后续 I6 离线开发可继续，但不能把 MiMo 每回合评价/生成稳定性视为已验收能力。

详细的 v3 八条未命中归因见
[`mimo-i5-v3-evaluator-drift-analysis.md`](../04-evaluation/mimo-i5-v3-evaluator-drift-analysis.md)。

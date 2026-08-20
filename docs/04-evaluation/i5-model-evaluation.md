# I5 real-model single-turn evaluation

> Provider note (2026-08-12): Bailian remains unchanged and its historical CNY budget is not
> transferable. Xiaomi MiMo is available as a separately configured provider with its own USD
> fuse and one-request smoke test; it has no authorized 25 x 3 run in this repository change.
> See [MiMo I5 integration](../03-integration/mimo-i5-integration.md).

## Scope and governance

I5 evaluates the existing I3 answer-evaluation/action-suggestion/question-generation pipeline. It does not add interview behavior and does not run the I6 resume-to-terminal flow.

The input is `eval/single-turn/cases.v1.json`: 25 cases, five domains, five preferred examples per dynamic action, three physical repetitions per case. The repository owner explicitly froze v1.0 on 2026-07-22 under DEC-11 and DEC-15. A real run refuses `DRAFT` data and never rewrites the dataset or labels.

Each result records the dataset SHA-256, fixed model and prompt versions, safe invocation metadata, retry use, structured evaluation/suggestion, model-suggested action, deterministic final action, generated question, automated hard-rule outcome and a separate semantic-review slot. Action accuracy is measured against the model suggestion; deterministic fallback is recorded but cannot inflate the model score.

The evaluation prompt is `evaluation-suggestion-v4` and the question prompt is
`question-generation-v3`. Paid diagnostics found that the model copied logical-envelope fields
into both physical result shapes. V2 states each exact physical shape and its forbidden envelope
fields. Evaluation v3 additionally made the existing exact-quote/UTF-16-offset evidence rule
explicit. Evaluation v4 tells the model to use the entire answer with deterministic `0..length`
offsets when the answer is already within the 240-character evidence limit. It does not change the
frozen contracts, evidence requirement, decision policy, actions, thresholds, or golden labels.
Question v3 makes the existing single-question hard rule explicit: exactly one full-width question
mark at the end and no chained question sentences.

Semantic relevance and forbidden-answer disclosure are not treated as deterministic facts. The first report contains `PENDING` labels and a review template. Codex may propose labels, but the final relevance threshold remains unset until the user confirms them.

## Thresholds

- Structured full-case success after the one shared automatic retry: at least 95% of 75 runs.
- Model-suggested action in the case's allowed set: at least 80% of structurally successful runs.
- Relevant and reasonable question with no forbidden disclosure: at least 80% of user-confirmed semantic reviews.
- Automated hard-rule pass: 100% of structurally successful runs.

Evaluation parsing and question generation share one automatic retry and one 30-second case deadline. A retry is never reset between the two operations.

## Cost and rate protection

The fixed Beijing snapshot is configured at a maximum I5 budget of CNY 4.99, leaving room under the previously approved CNY 5 total cap for the 56-token I3 smoke request. Before every request, the wrapper reserves a conservative upper bound from prompt characters and maximum completion tokens; it stops before a request could cross the ceiling. After a response it accounts the provider's actual input/output tokens. Missing token metadata is charged at the conservative upper bound.

Pricing and limits were verified on 2026-07-20 from the official Alibaba Cloud documentation. For `qwen3.7-plus-2026-05-26` in Beijing, the 0–256K tier is CNY 2 per million input tokens and CNY 8 per million non-thinking output tokens. The published fixed-snapshot limits are 600 RPM and 1,000,000 TPM; this runner is deliberately sequential, well below those limits.

- [Official model pricing](https://help.aliyun.com/zh/model-studio/model-pricing)
- [Official model rate limits](https://help.aliyun.com/zh/model-studio/rate-limit)

## Commands and outputs

Default verification is offline:

```text
mvn test
mvn package
```

After the golden set is frozen and the three existing Bailian variables are available to the process, run:

```powershell
.\scripts\run-i5-model-eval.ps1 -MaxBudgetCny 4.99
```

The script does not prompt for or print credentials. The run directory is created before the first
paid request. Two files are atomically replaced while the run advances:

- `budget.checkpoint.json`: a conservative reservation is written before every request, then
  reconciled with provider token metadata. An interrupted run therefore errs high instead of
  silently losing evidence of a potentially billed request.
- `checkpoint.json`: completed case results and current metrics, written after every repetition.

Final output is written under the same `eval/reports/<runId>/` directory:

- `details.json`: machine-readable 75-run details and metrics.
- `summary.md`: threshold and budget summary.
- `semantic-review.template.json`: explicit review worklist; it is not an automatic acceptance decision.

The output contracts are `eval/reports/single-turn-run.schema.json`,
`eval/reports/semantic-review.schema.json`, and `eval/reports/budget-checkpoint.schema.json`.
Existing run directories are never overwritten.

If a run is interrupted, do not start another paid run from the checkpoint automatically. First
confirm the already billed amount and explicitly choose the remaining budget; checkpoints are
evidence for that decision, not permission to spend again.

## Current acceptance status (2026-07-26)

The latest formal run, `i5-20260726-150744`, was stopped after 37 of 75 repetitions because the
action threshold had become mathematically unreachable. All 37 completed repetitions were
structurally successful and passed automated hard rules, but only 15 model suggestions were in the
frozen allowed-action sets (40.54%). Even if every remaining repetition had hit, the final maximum
would have been 53/75 (70.67%), below the required 80%.

The distribution was strongly biased: 28 of the first 37 suggestions were `FOLLOW_UP`, while the
model never suggested `CLARIFY` or `SWITCH_TOPIC`. The PRD and confirmed engineering design already
define the five action meanings and fallback order, but the current evaluation prompt does not yet
state them. No golden labels, thresholds, contracts, or deterministic decision rules were changed.
Semantic review was not started because the automatic action gate failed first.

Across all diagnostic and formal run directories, the conservative persisted cost upper bound is
CNY 1.867994, leaving more than CNY 3.13 below the approved CNY 5 total cap before accounting for
the negligible earlier 56-token smoke request. Another paid run requires explicit approval of the
next prompt version and a newly calculated remaining hard cap.

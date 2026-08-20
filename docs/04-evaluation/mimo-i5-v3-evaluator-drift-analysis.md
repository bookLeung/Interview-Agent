# MiMo I5 v3 仅评估器偏差分析

## 范围

本文是对隔离的 19 条仅评估器运行
`i5-mimo-evaluation-only-20260812-141337` 的离线分析。它比较冻结期望事实、模型事实及确定性的
`DecisionPolicy` 结果；不会改动 `cases.v2.json`、期望标签、策略或任何提示词。

本次运行使用 `answer-evaluation-frozen-plan-v3`、`mimo-v2.5`、JSON Mode 与禁用 thinking，
结构完成 19/19，确定性决策命中 11/19。

## 剩余的 8 条决策未命中

| 分组                           | Case                      | 冻结事实 → 模型事实                                                                                                | 确定性结果                                                                                                        | 判断                                                                  |
| ------------------------------ | ------------------------- | ------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------- |
| coverage 过早判为充分          | ST2-020、ST2-003、ST2-007 | `COMPLETE`、`CORRECT`、coverage 为 `INSUFFICIENT` → 其他事实相同，但 coverage 为 `SUFFICIENT`              | `SUFFICIENT` 导致 `SWITCH_TOPIC/NONE`；冻结 coverage 则会得到 `CONTINUE_CURRENT/RAISE/ADD_CONSTRAINT`       | 直接的、仍待解决的 coverage 边界提示问题。                            |
| 完整回答被当作必填缺口         | ST2-023                   | `COMPLETE`、无缺失点、coverage 为 `INSUFFICIENT` → `PARTIAL`、至少一个缺失点、coverage 仍为 `INSUFFICIENT` | 缺失点分支优先，得到`CONTINUE_CURRENT/KEEP/FILL_REQUIRED_GAP`，而不是 `ADD_CONSTRAINT`                        | completeness / 必填点边界问题。                                       |
| 阻塞歧义被当作可补缺口         | ST2-001、ST2-018、ST2-022 | `AMBIGUOUS`、阻塞澄清、correctness/completeness 为 `UNKNOWN` → `CLEAR`、无澄清、可评估事实加缺失点           | 缺失点导致`CONTINUE_CURRENT/KEEP/FILL_REQUIRED_GAP`；冻结阻塞歧义应得到 `CLARIFY_MEANING`                     | interpretability / clarification 边界问题；下次改提示前需要语义复核。 |
| 需要前置知识被当作普通错误回答 | ST2-014                   | `NEEDS_PREREQUISITE_CHECK` → `AT_LEVEL`；两边均保留 incorrect / insufficient 与缺失点                          | 模型事实不会触发降级，最终落入`SWITCH_TOPIC/NONE`；冻结事实则得到 `CONTINUE_CURRENT/LOWER/CHECK_PREREQUISITE` | difficultyFit 边界问题。                                              |

## 策略路径确认

上述结果是当前确定性策略对输入事实的预期响应，而不是另一处策略 bug：

1. 前置保护规则之后，`coverageAssessment=SUFFICIENT` 会关闭或切换主题。
2. 清晰且相关、但存在必填点缺口的回答，会先进入 `FILL_REQUIRED_GAP`；不会再由 completeness/depth 进入 `ADD_CONSTRAINT`。
3. 阻塞澄清需求会在必填缺口分支之前进入 `CLARIFY_MEANING`。
4. 仍可降低难度时，`NEEDS_PREREQUISITE_CHECK` 会进入 `CHECK_PREREQUISITE`；`AT_LEVEL` 不会。

## 结论

8 条未命中可分为 4 条 coverage 相关（包含 ST2-023）、3 条 clarification 相关，以及 1 条
difficultyFit 相关。首次 v3 改动已经实质改善 coverage 准确率，但尚未消除 `SUFFICIENT` 的积极判定
阈值问题，也尚未稳定区分“遗漏必填点”与“增加新约束”。

~~不要依据本文改动冻结标签或 `DecisionPolicy`。在修改 v4 prompt 前，应先人工确认 3 条
`CLARIFY_MEANING` 的冻结语义，尤其确认其中的模糊表达是否确实会改变正确性/完整性判断，而不是仅仅
没有说明某个必填点。若后续批准做窄幅提示改动，应只针对 4 条 coverage/completeness 样本；在完成
该复核前，保留 v3 的 clarification 表述。~~

已人工确认3 条`CLARIFY_MEANING` 的冻结语义。曾尝试过 v4 prompt，认为帮助不大，考虑跳过当前阶段。

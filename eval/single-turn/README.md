# Single-turn evaluation set

`cases.v1.json` contains 25 frozen v1.0 cases: five each for Java, Spring, MySQL, Redis and project experience, and five preferred cases for each dynamic action. The repository owner explicitly approved the exact prior DRAFT content on 2026-07-22 under DEC-11; the approval record and prior SHA-256 are stored in the dataset change log.

Each real-model case runs three times. Mock tests never consume real-model reports and real runs must never rewrite this file automatically. Any future label change requires a new version plus a reason and affected case IDs.

`cases.v2.json` is frozen as v2.0 on 2026-08-12 with repository-owner approval.
The frozen SHA-256 is `0fde893d5c95c24fb2a2cbf824baa9f7a88aad3b9d718dd8bc88adae49644a83`.
Each v2 case separates `assessmentPlan` from
`expectedFacts`: required criteria and optional depth points model the frozen
production scope, while `expectedMissingPoints` is a golden-only sentinel. That
sentinel must never be copied into production schemas, evaluator prompts or
question-generation prompts. The frozen acceptance thresholds are: structural success
at least 95%, fact-field accuracy at least 80% both overall and for every individual
fact field, deterministic decision and automated hard-rule pass rates at 100%, and
user-confirmed relevant/reasonable and purpose-executed rates at least 80%.

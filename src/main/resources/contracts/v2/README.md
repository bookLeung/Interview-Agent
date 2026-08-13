# Contract v2

Version `2.0` removes model-produced action suggestions. The answer evaluator emits
only `AnswerEvaluationFacts`; the deterministic policy owns topic, difficulty, and
question-purpose decisions. Question generation receives the exact frozen question
already shown to the candidate, previously presented question texts, the decided
purpose, and an optional `SafeFocusDimension`. It never receives the topic objective,
capability catalog names/refs, criterion, missing-point, evaluation, or golden
content/IDs. Clarification has no knowledge focus. The old trigger remains
compatibility output.

`generated-question.schema.json` now describes an atomic question plus
assessment-plan draft. A criterion draft contains only a description and a controlled
focus-dimension enum, never a capability reference or model-authored free-text cue.
Required dimensions are globally unique in one plan. The model never produces IDs,
source, hash or freeze time; the application injects the backend capability reference,
validates and signs the draft before persistence. The answer
evaluator receives frozen required criteria and optional depth points. Optional
points cannot become missing required points, and `LEGACY_UNPLANNED` input has no
required-point scope.

# Offline fixtures

- `profiles/` contains validated, synthetic structured-resume output.
- `plans/` contains a fixed five-topic plan so I1 can test the engine without upstream model variance.
- `mock-model/` contains scripted logical model outputs. Scripted adapters replace only model ports; the future engine, policy, counters, audit and persistence must remain real.
- `preparation/resumes/` contains synthetic, already-sanitized plain-text resumes covering Chinese with internship, English without internship, mixed-language without internship, and no-technical-anchor inputs.
- `preparation/jds/` contains an in-scope Redis JD and an intentionally out-of-scope frontend JD. JD text is never treated as resume experience evidence.

The fixture inventory and JSON fixture-to-contract mapping are recorded in `fixture-manifest.v1.json`. Text fixtures have explicit fixture types and expected properties instead of a JSON Schema. Default tests are offline and never read `DASHSCOPE_API_KEY` or `BAILIAN_WORKSPACE_ID`.

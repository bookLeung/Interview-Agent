# I4 preparation pipeline

## Scope

I4 implements the phase-1 plain-text preparation path only: deterministic sanitization, language detection, structured resume parsing, deterministic plan validation, durable checkpoints and the atomic transition from `PREPARING` to `READY`. The existing `createReady` path remains available for fixed Profile/Plan fixtures and does not invoke a model.

PDF, a user-facing Web page, voice, question bank/RAG, full reports, I5 real-model effect evaluation and multi-Agent runtime orchestration remain out of scope.

## Fixed flow and boundaries

1. `CreateInterview` accepts required resume text and optional JD text. Input validation occurs before a work item is created and does not consume retry budget.
2. The application sanitizes explicit and conservative unlabelled name/address patterns, then persists only the sanitized fixed context, catalog version and application-allocated Profile/Plan/Topic identifiers.
3. The resume parser receives no JD. Its output must pass the v1 Schema plus evidence, ownership, capability and application-allocated-ID checks before the Profile checkpoint is saved.
4. The planner receives the validated Profile, optional sanitized JD and the complete Java backend capability catalog. Its output must contain exactly five application-allocated topics and pass `PlanPolicy`.
5. The complete versioned Profile and Plan envelopes (including refs, producer and warnings) are retained. Profile, Plan, the final audit events and the version-2 `READY` snapshot become visible in one transaction. Failures never expose a partial plan or advance the session.

The default plan quotas are 2 internship + 2 project + 1 independent foundation when both internship and project evidence exist, and 3 project + 2 independent foundation when there is no internship. If internship exists but project evidence does not, the two project slots become experience-related foundation topics; with technical anchors but no experience, all five slots are independent foundation topics. Evidence is never duplicated or invented. A JD may influence at most one in-scope independent-foundation topic and cannot become candidate experience. A resume with no technical anchor is rejected instead of receiving a generic plan.

## Retry and recovery invariants

- Resume parsing and planning share one persisted automatic retry for the entire preparation work item.
- Explicit developer retries are unlimited for preparation, do not reset the automatic retry, and each start a new 60-second overall deadline. This I4 rule was explicitly confirmed on 2026-07-20 and is distinct from the two-retry terminal policy for interview turns.
- A failed parse remains at `INPUT_ACCEPTED`; a failed plan remains at `RESUME_PARSED`. Retry resumes from that durable checkpoint and never repeats a successful parse.
- The session remains `PREPARING` after timeout, invalid output or upstream failure. Local committed state is authoritative after restart.
- Recovery refuses to continue when the runtime capability catalog version differs from the fixed preparation context.
- Every physical model attempt stores only safe metadata. Prompts, original inputs, raw responses and credentials are not stored in invocation or audit records.
- A successful physical attempt whose deadline expires or whose checkpoint transaction fails is retained as an orphan invocation; it is auditable but cannot be adopted as a formal output on retry.

## Verification isolation

Default Maven tests force `interview.real-model.enabled=false`; they neither read Bailian environment variables nor use external networking. I4 validation uses synthetic text fixtures, scripted gateways and H2. The paid Bailian smoke test remains a separate I3-only opt-in profile, and the I5 model-effect evaluation has not been run as part of I4.

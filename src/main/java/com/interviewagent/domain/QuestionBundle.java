package com.interviewagent.domain;

import java.time.Instant;

/** Insert-only question + assessment-plan aggregate. */
public record QuestionBundle(
        String bundleId,
        String sessionId,
        String issuerWorkId,
        InterviewQuestion question,
        QuestionAssessmentPlan assessmentPlan,
        QuestionBundleSource source,
        Instant frozenAt,
        String questionFingerprint,
        String canonicalSha256
) {
}

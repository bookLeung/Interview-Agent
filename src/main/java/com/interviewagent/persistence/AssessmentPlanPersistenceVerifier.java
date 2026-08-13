package com.interviewagent.persistence;

import com.interviewagent.application.QuestionBundleIssuer;
import com.interviewagent.domain.QuestionAssessmentPlan;
import com.interviewagent.domain.QuestionBundle;
import com.interviewagent.domain.SessionStatus;

/** Enforces the explicit snapshot policy; bundle presence is never used to infer legacy mode. */
public final class AssessmentPlanPersistenceVerifier {
    private AssessmentPlanPersistenceVerifier() {
    }

    public static void verify(StoredSession stored, JdbcInterviewStore store, PersistenceJsonCodec codec) {
        verifyPolicyMetadata(stored);
        // 终态快照有意不保留当前题目。已完成题目的题目卡在每次提交前均已校验；恢复时仍应允许
        // I6 生成确定性结果，而不能将正常终态误判为数据损坏。
        if (!stored.planRequired() || stored.session().sessionStatus() == SessionStatus.PREPARING
                || stored.session().terminal()) {
            return;
        }

        QuestionBundle bundle;
        if (stored.session().sessionStatus() == SessionStatus.READY) {
            bundle = store.findPreparedInitialQuestionBundle(stored.session().sessionId())
                    .orElseThrow(() -> new StateIntegrityException(
                            "plan-required READY session has no frozen initial question bundle"));
        } else {
            if (stored.session().currentQuestion() == null) {
                throw new StateIntegrityException("plan-required session has no current question");
            }
            bundle = store.findQuestionBundle(stored.session().sessionId(),
                            stored.session().currentQuestion().questionId())
                    .orElseThrow(() -> new StateIntegrityException(
                            "plan-required current question has no frozen question bundle"));
        }
        QuestionBundleIssuer.verify(bundle, codec);
    }

    public static QuestionAssessmentPlan currentPlan(StoredSession stored, JdbcInterviewStore store,
                                                       PersistenceJsonCodec codec) {
        verify(stored, store, codec);
        if (!stored.planRequired()) {
            if (stored.session().currentQuestion() == null) {
                throw new StateIntegrityException("legacy session has no current question");
            }
            return QuestionAssessmentPlan.legacyUnplanned(stored.session().currentQuestion().questionId());
        }
        if (stored.session().currentQuestion() == null) {
            throw new StateIntegrityException("plan-required session has no current question");
        }
        return store.findQuestionBundle(stored.session().sessionId(), stored.session().currentQuestion().questionId())
                .orElseThrow(() -> new StateIntegrityException(
                        "plan-required current question has no frozen question bundle"))
                .assessmentPlan();
    }

    private static void verifyPolicyMetadata(StoredSession stored) {
        boolean frozen = stored.planRequired()
                && JdbcInterviewStore.FROZEN_PLAN_POLICY_V1.equals(stored.assessmentPolicyVersion());
        boolean legacy = !stored.planRequired()
                && JdbcInterviewStore.LEGACY_UNPLANNED_POLICY_V0.equals(stored.assessmentPolicyVersion());
        if (!frozen && !legacy) {
            throw new StateIntegrityException("snapshot assessment policy metadata is inconsistent");
        }
    }
}

package com.interviewagent.model.contract.v1;

public record ContractRef(RefType type, String id, Integer version) {
    public enum RefType {
        RESUME_PROFILE, EXPERIENCE, EVIDENCE, PLAN, TOPIC, QUESTION, ANSWER,
        EVALUATION, MISSING_POINT, CLARIFICATION_NEED, CAPABILITY, SNAPSHOT, TURN_WORK,
        ASSESSMENT_PLAN, REQUIRED_CRITERION
    }
}

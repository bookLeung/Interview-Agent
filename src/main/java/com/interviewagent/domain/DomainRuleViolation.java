package com.interviewagent.domain;

public final class DomainRuleViolation extends IllegalStateException {
    public DomainRuleViolation(String message) {
        super(message);
    }
}

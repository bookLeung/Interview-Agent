package com.interviewagent.evaluation;

/** Stops a paid evaluation before the next request could exceed the configured CNY ceiling. */
public final class EvaluationBudgetExceededException extends RuntimeException {
    public EvaluationBudgetExceededException(String message) {
        super(message);
    }
}

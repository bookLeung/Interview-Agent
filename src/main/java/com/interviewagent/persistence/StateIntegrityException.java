package com.interviewagent.persistence;

public final class StateIntegrityException extends RuntimeException {
    public StateIntegrityException(String message) {
        super(message);
    }
}

package com.interviewagent.persistence;

public final class OptimisticSnapshotLockException extends RuntimeException {
    public OptimisticSnapshotLockException(String sessionId, long expectedVersion) {
        super("snapshot update lost optimistic lock for " + sessionId + " at version " + expectedVersion);
    }
}

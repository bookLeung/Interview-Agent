package com.interviewagent.application;

import java.util.UUID;

public final class UuidIdentifierGenerator implements IdentifierGenerator {
    @Override
    public String nextId(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }
}

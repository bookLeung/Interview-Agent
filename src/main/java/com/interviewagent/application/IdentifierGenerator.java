package com.interviewagent.application;

@FunctionalInterface
public interface IdentifierGenerator {
    String nextId(String prefix);
}

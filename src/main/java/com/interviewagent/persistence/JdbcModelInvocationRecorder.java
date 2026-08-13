package com.interviewagent.persistence;

import com.interviewagent.model.gateway.ModelInvocationRecord;
import com.interviewagent.model.gateway.ModelInvocationRecorder;

public final class JdbcModelInvocationRecorder implements ModelInvocationRecorder {
    private final JdbcInterviewStore store;

    public JdbcModelInvocationRecorder(JdbcInterviewStore store) {
        this.store = store;
    }

    @Override
    public void record(ModelInvocationRecord record) {
        store.insertModelInvocation(record);
    }
}

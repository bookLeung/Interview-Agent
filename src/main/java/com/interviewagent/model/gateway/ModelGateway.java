package com.interviewagent.model.gateway;

/**
 * Supplier-neutral port for one structured-model attempt.
 *
 * <p>Implementations must not retry internally. The caller owns the persisted, per-work automatic
 * retry allowance and may invoke this port again only after consulting {@link AutomaticRetryPolicy}.
 */
@FunctionalInterface
public interface ModelGateway {
    ModelResponse invokeOnce(ModelRequest request, OperationDeadline deadline);
}

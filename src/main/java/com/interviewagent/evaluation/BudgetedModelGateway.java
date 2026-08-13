package com.interviewagent.evaluation;

import com.interviewagent.model.gateway.ModelGateway;
import com.interviewagent.model.gateway.ModelGatewayException;
import com.interviewagent.model.gateway.ModelInvocationMetadata;
import com.interviewagent.model.gateway.ModelRequest;
import com.interviewagent.model.gateway.ModelResponse;
import com.interviewagent.model.gateway.ModelTokenUsage;
import com.interviewagent.model.gateway.OperationDeadline;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/** Real-eval-only cost fuse using the fixed Beijing snapshot's published per-token prices. */
public final class BudgetedModelGateway implements ModelGateway {
    public static final BigDecimal INPUT_CNY_PER_MILLION = new BigDecimal("2");
    public static final BigDecimal OUTPUT_CNY_PER_MILLION = new BigDecimal("8");
    public static final BigDecimal MAX_I5_BUDGET_CNY = new BigDecimal("4.99");
    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    private final ModelGateway delegate;
    private final BigDecimal budgetCny;
    private final Consumer<BudgetSnapshot> checkpoint;
    private final Set<String> accountedResponses = new HashSet<>();
    private BigDecimal actualCostCny = BigDecimal.ZERO;
    private long promptTokens;
    private long completionTokens;

    public BudgetedModelGateway(ModelGateway delegate, BigDecimal budgetCny) {
        this(delegate, budgetCny, snapshot -> { });
    }

    public BudgetedModelGateway(ModelGateway delegate, BigDecimal budgetCny,
                                Consumer<BudgetSnapshot> checkpoint) {
        this.delegate = java.util.Objects.requireNonNull(delegate, "delegate");
        this.budgetCny = requireBudget(budgetCny);
        this.checkpoint = java.util.Objects.requireNonNull(checkpoint, "checkpoint");
    }

    @Override
    public synchronized ModelResponse invokeOnce(ModelRequest request, OperationDeadline deadline) {
        BigDecimal worstNextRequest = cost(estimatedInputUpperBound(request), request.maxCompletionTokens());
        if (actualCostCny.add(worstNextRequest).compareTo(budgetCny) > 0) {
            throw new EvaluationBudgetExceededException("I5 budget fuse stopped before request: spent="
                    + actualCostCny + ", nextUpperBound=" + worstNextRequest + ", budget=" + budgetCny);
        }
        // Reserve before the paid call. A killed process leaves a conservative cost checkpoint.
        actualCostCny = actualCostCny.add(worstNextRequest);
        publishCheckpoint();
        try {
            ModelResponse response = delegate.invokeOnce(request, deadline);
            reconcile(response.metadata(), worstNextRequest);
            return response;
        } catch (ModelGatewayException failure) {
            failure.metadata().ifPresent(metadata -> reconcile(metadata, worstNextRequest));
            throw failure;
        }
    }

    public synchronized BudgetSnapshot snapshot() {
        return new BudgetSnapshot(budgetCny, actualCostCny.setScale(6, RoundingMode.HALF_UP),
                promptTokens, completionTokens);
    }

    private void reconcile(ModelInvocationMetadata metadata, BigDecimal reservation) {
        String identity = metadata.responseId() == null
                ? metadata.startedAt() + ":" + metadata.attemptIndex() + ":" + metadata.httpStatus()
                : metadata.responseId();
        if (!accountedResponses.add(identity)) {
            return;
        }
        ModelTokenUsage usage = metadata.tokenUsage();
        if (usage.promptTokens() != null && usage.completionTokens() != null) {
            promptTokens += usage.promptTokens();
            completionTokens += usage.completionTokens();
            actualCostCny = actualCostCny.subtract(reservation)
                    .add(cost(usage.promptTokens(), usage.completionTokens()));
        }
        publishCheckpoint();
    }

    private void publishCheckpoint() {
        checkpoint.accept(snapshot());
    }

    private long estimatedInputUpperBound(ModelRequest request) {
        return 2L * (request.systemPrompt().length() + request.userPrompt().length());
    }

    private BigDecimal cost(long inputTokens, long outputTokens) {
        return INPUT_CNY_PER_MILLION.multiply(BigDecimal.valueOf(inputTokens)).divide(ONE_MILLION)
                .add(OUTPUT_CNY_PER_MILLION.multiply(BigDecimal.valueOf(outputTokens)).divide(ONE_MILLION));
    }

    private BigDecimal requireBudget(BigDecimal value) {
        java.util.Objects.requireNonNull(value, "budgetCny");
        if (value.signum() <= 0 || value.compareTo(MAX_I5_BUDGET_CNY) > 0) {
            throw new IllegalArgumentException("I5 budget must be within (0, 4.99] CNY");
        }
        return value;
    }

    public record BudgetSnapshot(BigDecimal budgetCny, BigDecimal estimatedActualCostCny,
                                 long promptTokens, long completionTokens) {
    }
}

package com.interviewagent.evaluation.mimo;

import com.interviewagent.evaluation.EvaluationBudgetExceededException;
import com.interviewagent.evaluation.BudgetedModelGateway;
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

/** MiMo-only USD cost fuse. It deliberately does not share Bailian pricing or budget state. */
public final class MimoBudgetedModelGateway implements ModelGateway {
    /**
     * Pay-as-you-go, overseas, cache-miss rates for the fixed {@code mimo-v2.5} model.
     * Using cache-miss input pricing keeps the per-request reservation conservative.
     */
    public static final BigDecimal INPUT_USD_PER_MILLION = new BigDecimal("0.14");
    public static final BigDecimal OUTPUT_USD_PER_MILLION = new BigDecimal("0.28");
    public static final BigDecimal MAX_I5_MIMO_BUDGET_USD = new BigDecimal("1.00");
    /**
     * Conservative reporting bridge for the v2 report schema, which predates a USD provider and
     * only has CNY-named budget fields. This is a budget-envelope conversion (10 CNY per USD),
     * not an FX quote; the accompanying MiMo checkpoint remains authoritative in USD.
     */
    public static final BigDecimal REPORTING_CNY_PER_USD_BUDGET_ENVELOPE = new BigDecimal("10");
    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");

    private final ModelGateway delegate;
    private final BigDecimal budgetUsd;
    private final Consumer<BudgetSnapshot> checkpoint;
    private final Set<String> accountedResponses = new HashSet<>();
    private BigDecimal estimatedActualCostUsd = BigDecimal.ZERO;
    private long promptTokens;
    private long completionTokens;

    public MimoBudgetedModelGateway(ModelGateway delegate, BigDecimal budgetUsd,
                                    Consumer<BudgetSnapshot> checkpoint) {
        this.delegate = java.util.Objects.requireNonNull(delegate, "delegate");
        this.budgetUsd = requireBudget(budgetUsd);
        this.checkpoint = java.util.Objects.requireNonNull(checkpoint, "checkpoint");
    }

    @Override
    public synchronized ModelResponse invokeOnce(ModelRequest request, OperationDeadline deadline) {
        BigDecimal reservation = cost(2L * (request.systemPrompt().length() + request.userPrompt().length()),
                request.maxCompletionTokens());
        if (estimatedActualCostUsd.add(reservation).compareTo(budgetUsd) > 0) {
            throw new EvaluationBudgetExceededException("MiMo I5 budget fuse stopped before request");
        }
        estimatedActualCostUsd = estimatedActualCostUsd.add(reservation);
        publish();
        try {
            ModelResponse response = delegate.invokeOnce(request, deadline);
            reconcile(response.metadata(), reservation);
            return response;
        } catch (ModelGatewayException failure) {
            failure.metadata().ifPresent(metadata -> reconcile(metadata, reservation));
            throw failure;
        }
    }

    public synchronized BudgetSnapshot snapshot() {
        return new BudgetSnapshot(budgetUsd, estimatedActualCostUsd.setScale(6, RoundingMode.HALF_UP),
                promptTokens, completionTokens);
    }

    /**
     * Keeps the frozen v2 report contract usable without making MiMo share Bailian prices.
     * Consumers must label this as a conservative budget envelope and retain {@link #snapshot()}.
     */
    public synchronized BudgetedModelGateway.BudgetSnapshot toI5ReportBudgetSnapshot() {
        BudgetSnapshot snapshot = snapshot();
        return new BudgetedModelGateway.BudgetSnapshot(
                snapshot.budgetUsd().multiply(REPORTING_CNY_PER_USD_BUDGET_ENVELOPE),
                snapshot.estimatedActualCostUsd().multiply(REPORTING_CNY_PER_USD_BUDGET_ENVELOPE),
                snapshot.promptTokens(), snapshot.completionTokens());
    }

    private void reconcile(ModelInvocationMetadata metadata, BigDecimal reservation) {
        String identity = metadata.responseId() == null ? metadata.startedAt() + ":" + metadata.attemptIndex()
                + ":" + metadata.httpStatus() : metadata.responseId();
        if (!accountedResponses.add(identity)) return;
        ModelTokenUsage usage = metadata.tokenUsage();
        if (usage.promptTokens() != null && usage.completionTokens() != null) {
            promptTokens += usage.promptTokens();
            completionTokens += usage.completionTokens();
            estimatedActualCostUsd = estimatedActualCostUsd.subtract(reservation)
                    .add(cost(usage.promptTokens(), usage.completionTokens()));
        }
        publish();
    }

    private void publish() { checkpoint.accept(snapshot()); }

    private static BigDecimal cost(long input, long output) {
        return INPUT_USD_PER_MILLION.multiply(BigDecimal.valueOf(input)).divide(ONE_MILLION)
                .add(OUTPUT_USD_PER_MILLION.multiply(BigDecimal.valueOf(output)).divide(ONE_MILLION));
    }

    private static BigDecimal requireBudget(BigDecimal value) {
        java.util.Objects.requireNonNull(value, "budgetUsd");
        if (value.signum() <= 0 || value.compareTo(MAX_I5_MIMO_BUDGET_USD) > 0) {
            throw new IllegalArgumentException("MiMo I5 budget must be within (0, 1.00] USD");
        }
        return value;
    }

    public record BudgetSnapshot(BigDecimal budgetUsd, BigDecimal estimatedActualCostUsd,
                                 long promptTokens, long completionTokens) { }
}

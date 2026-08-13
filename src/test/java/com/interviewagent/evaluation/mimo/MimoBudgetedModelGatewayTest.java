package com.interviewagent.evaluation.mimo;

import com.interviewagent.domain.ProducerRole;
import com.interviewagent.model.gateway.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MimoBudgetedModelGatewayTest {
    @Test
    void isolatesMimoUsdBudgetAndReconcilesProviderTokens() {
        AtomicInteger calls = new AtomicInteger();
        ModelGateway delegate = (request, deadline) -> {
            calls.incrementAndGet();
            Instant now = Instant.now();
            return new ModelResponse("{}", new ModelInvocationMetadata("MIMO", "global",
                    "mimo-api-v1", "mimo-v2.5", "mimo-v2.5", "mimo-v2.5-json-nonthinking-v1",
                    request.promptVersion(), request.contractVersion(), "response-1", "stop",
                    new ModelTokenUsage(10, 5, 15), now, now, request.attemptIndex(), 200, null));
        };
        MimoBudgetedModelGateway gateway = new MimoBudgetedModelGateway(delegate, new BigDecimal("0.01"), b -> { });
        gateway.invokeOnce(request(), OperationDeadline.after(Clock.systemUTC(), Duration.ofSeconds(1)));
        assertThat(calls).hasValue(1);
        assertThat(gateway.snapshot().promptTokens()).isEqualTo(10);
        assertThat(gateway.snapshot().completionTokens()).isEqualTo(5);
    }

    @Test
    void stopsBeforeAnyCallWhenMimoBudgetCannotReserveRequest() {
        AtomicInteger calls = new AtomicInteger();
        MimoBudgetedModelGateway gateway = new MimoBudgetedModelGateway((r, d) -> { calls.incrementAndGet(); return null; },
                new BigDecimal("0.000001"), b -> { });
        assertThatThrownBy(() -> gateway.invokeOnce(request(), OperationDeadline.after(Clock.systemUTC(), Duration.ofSeconds(1))))
                .isInstanceOf(com.interviewagent.evaluation.EvaluationBudgetExceededException.class);
        assertThat(calls).hasValue(0);
    }

    private ModelRequest request() {
        return new ModelRequest("mimo-budget-test", ProducerRole.ANSWER_EVALUATOR, "1.0", "prompt-v1",
                "mimo-v2.5-json-nonthinking-v1", "Return JSON.", "Return JSON {}", 64, 0, List.of());
    }
}

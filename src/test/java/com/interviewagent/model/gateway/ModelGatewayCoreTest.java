package com.interviewagent.model.gateway;

import com.interviewagent.domain.ProducerRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ModelGatewayCoreTest {
    private static final Instant START = Instant.parse("2026-07-19T12:00:00Z");

    @Test
    void requestAndResponseToStringRedactPromptAndRawModelContent() {
        String secretPrompt = "Return JSON containing candidate-secret-answer";
        String rawResponse = "{\"answer\":\"candidate-secret-answer\"}";
        ModelRequest request = request(secretPrompt);
        ModelResponse response = new ModelResponse(rawResponse, metadata(0));

        assertThat(request.toString())
                .doesNotContain(secretPrompt)
                .doesNotContain("candidate-secret-answer")
                .contains("<redacted:");
        assertThat(response.toString())
                .doesNotContain(rawResponse)
                .doesNotContain("candidate-secret-answer")
                .contains("<redacted:");
    }

    @Test
    void structuredRequestRequiresJsonKeywordAndValidAttemptSettings() {
        assertThatThrownBy(() -> request("只返回一个对象"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JSON");
        assertThatThrownBy(() -> new ModelRequest(
                "op-1", ProducerRole.QUESTION_GENERATOR, "1.0", "prompt-v1", "config-v1",
                "Return JSON", "input", 0, 0, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxCompletionTokens");
        assertThatThrownBy(() -> new ModelRequest(
                "op-1", ProducerRole.QUESTION_GENERATOR, "1.0", "prompt-v1", "config-v1",
                "Return JSON", "input", 100, -1, List.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("attemptIndex");
    }

    @Test
    void gatewayPortRepresentsExactlyOneAttemptPerInvocation() {
        AtomicInteger attempts = new AtomicInteger();
        ModelGateway gateway = (request, deadline) -> {
            attempts.incrementAndGet();
            return new ModelResponse("{}", metadata(request.attemptIndex()));
        };

        ModelResponse response = gateway.invokeOnce(
                request("Return JSON"),
                OperationDeadline.after(Clock.fixed(START, ZoneOffset.UTC), Duration.ofSeconds(30)));

        assertThat(attempts).hasValue(1);
        assertThat(response.metadata().attemptIndex()).isZero();
    }

    @Test
    void metadataProvidesDurationWithoutSensitivePayloadFields() {
        ModelInvocationMetadata metadata = metadata(1);

        assertThat(metadata.durationMs()).isEqualTo(125);
        assertThat(metadata.tokenUsage()).isEqualTo(new ModelTokenUsage(12, 8, 20));
        assertThat(metadata.toString()).doesNotContain("prompt=").doesNotContain("rawResponse");
        assertThatThrownBy(() -> new ModelTokenUsage(-1, 1, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void classifiedExceptionExposesStableCategoryAndOptionalMetadata() {
        ModelGatewayException failure = new ModelGatewayException(
                ModelErrorCategory.MODEL_RATE_LIMITED,
                "supplier request was rate limited",
                null,
                metadata(0));

        assertThat(failure.category()).isEqualTo(ModelErrorCategory.MODEL_RATE_LIMITED);
        assertThat(failure.automaticallyRetryable()).isTrue();
        assertThat(failure.metadata()).contains(metadata(0));
    }

    @ParameterizedTest
    @EnumSource(value = ModelErrorCategory.class, names = {
            "MODEL_NETWORK_ERROR", "MODEL_TIMEOUT", "MODEL_RATE_LIMITED",
            "MODEL_PROVIDER_UNAVAILABLE", "MODEL_OUTPUT_TRUNCATED", "INVALID_MODEL_OUTPUT"
    })
    void retryableFailuresMayConsumeOnlyAnUnusedPersistedAllowance(ModelErrorCategory category) {
        MutableClock clock = new MutableClock(START);
        OperationDeadline deadline = OperationDeadline.after(clock, Duration.ofSeconds(30));
        AutomaticRetryPolicy policy = new AutomaticRetryPolicy(Duration.ofSeconds(5));

        RetryDecision allowed = policy.decide(category, false, Duration.ofSeconds(2), deadline);
        RetryDecision alreadyUsed = policy.decide(category, true, Duration.ZERO, deadline);

        assertThat(allowed.shouldRetry()).isTrue();
        assertThat(allowed.delay()).isEqualTo(Duration.ofSeconds(2));
        assertThat(alreadyUsed.shouldRetry()).isFalse();
        assertThat(alreadyUsed.reason())
                .isEqualTo(RetryDecision.Reason.AUTOMATIC_RETRY_ALREADY_USED);
    }

    @ParameterizedTest
    @EnumSource(value = ModelErrorCategory.class, names = {
            "MODEL_ACCOUNT_ERROR", "MODEL_REQUEST_INVALID", "MODEL_AUTH_OR_CONFIG_ERROR"
    })
    void permanentFailuresNeverConsumeAutomaticRetryAllowance(ModelErrorCategory category) {
        AutomaticRetryPolicy policy = new AutomaticRetryPolicy(Duration.ofSeconds(5));
        OperationDeadline deadline = OperationDeadline.after(
                Clock.fixed(START, ZoneOffset.UTC), Duration.ofSeconds(30));

        RetryDecision decision = policy.decide(category, false, Duration.ZERO, deadline);

        assertThat(decision.shouldRetry()).isFalse();
        assertThat(decision.reason()).isEqualTo(RetryDecision.Reason.NON_RETRYABLE_CATEGORY);
    }

    @Test
    void retryBackoffAndSecondAttemptMustBothFitInsideOverallDeadline() {
        MutableClock clock = new MutableClock(START);
        OperationDeadline deadline = OperationDeadline.after(clock, Duration.ofSeconds(10));
        AutomaticRetryPolicy policy = new AutomaticRetryPolicy(Duration.ofSeconds(5));

        clock.advance(Duration.ofSeconds(4));
        RetryDecision insufficient = policy.decide(
                ModelErrorCategory.MODEL_RATE_LIMITED, false, Duration.ofSeconds(2), deadline);
        clock.advance(Duration.ofSeconds(6));
        RetryDecision expired = policy.decide(
                ModelErrorCategory.MODEL_TIMEOUT, false, Duration.ZERO, deadline);

        assertThat(insufficient.reason()).isEqualTo(RetryDecision.Reason.INSUFFICIENT_TIME);
        assertThat(expired.reason()).isEqualTo(RetryDecision.Reason.DEADLINE_EXPIRED);
    }

    @Test
    void deadlineProducesAttemptBudgetWhilePreservingLaterWorkReserve() {
        MutableClock clock = new MutableClock(START);
        OperationDeadline deadline = OperationDeadline.after(clock, Duration.ofSeconds(30));

        assertThat(deadline.boundedAttemptTimeout(Duration.ofSeconds(20), Duration.ofSeconds(15)))
                .isEqualTo(Duration.ofSeconds(15));
        clock.advance(Duration.ofSeconds(27));
        assertThat(deadline.boundedAttemptTimeout(Duration.ofSeconds(20), Duration.ofSeconds(5)))
                .isZero();
        clock.advance(Duration.ofSeconds(3));
        assertThat(deadline.expired()).isTrue();
        assertThat(deadline.remaining()).isZero();
    }

    private static ModelRequest request(String systemPrompt) {
        return new ModelRequest(
                "op-1", ProducerRole.QUESTION_GENERATOR, "1.0", "prompt-v1", "config-v1",
                systemPrompt, "candidate input", 500, 0, List.of());
    }

    private static ModelInvocationMetadata metadata(int attemptIndex) {
        return new ModelInvocationMetadata(
                "BAILIAN", "cn-beijing", "base-url-v1",
                "qwen3.7-plus-2026-05-26", "qwen3.7-plus-2026-05-26",
                "config-v1", "prompt-v1", "1.0", "resp-1", "stop",
                new ModelTokenUsage(12, 8, 20), START, START.plusMillis(125),
                attemptIndex, 200, null);
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}

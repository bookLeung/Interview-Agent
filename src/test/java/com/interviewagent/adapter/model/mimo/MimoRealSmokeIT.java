package com.interviewagent.adapter.model.mimo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewagent.domain.ProducerRole;
import com.interviewagent.model.gateway.ModelRequest;
import com.interviewagent.model.gateway.ModelResponse;
import com.interviewagent.model.gateway.OperationDeadline;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Explicit, paid, exactly-one-request MiMo smoke test. Excluded from default Surefire patterns. */
class MimoRealSmokeIT {
    @Test
    void fixedModelReturnsJsonModeOutputAndSanitizedMetadata() throws Exception {
        assertThat(System.getProperty("interview.real-model.enabled")).isEqualTo("true");
        Clock clock = Clock.systemUTC();
        MimoModelConfig config = MimoEnvironmentConfig.from(System.getenv());
        ModelResponse response = new MimoOpenAiModelGateway(config, clock).invokeOnce(new ModelRequest(
                "mimo-real-smoke-v1", ProducerRole.ANSWER_EVALUATOR, "1.0", "mimo-smoke-json-v1",
                config.modelConfigVersion(), "Return exactly one JSON object. Do not include Markdown or reasoning.",
                "Return JSON with exactly one field named status and the value ok.", 64, 0, List.of()),
                OperationDeadline.after(clock, Duration.ofSeconds(30)));
        JsonNode json = new ObjectMapper().readTree(response.structuredContentJson());
        assertThat(json.isObject()).isTrue();
        assertThat(json.path("status").asText()).isEqualTo("ok");
        assertThat(response.metadata().provider()).isEqualTo("MIMO");
        assertThat(response.metadata().requestedModel()).isEqualTo(MimoModelConfig.FIXED_MODEL);
        assertThat(response.metadata().finishReason()).isEqualTo("stop");
        System.out.printf("MiMo smoke passed: provider=%s model=%s totalTokens=%s%n",
                response.metadata().provider(), response.metadata().requestedModel(),
                response.metadata().tokenUsage().totalTokens());
    }
}

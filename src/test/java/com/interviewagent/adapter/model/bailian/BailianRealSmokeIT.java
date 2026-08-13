package com.interviewagent.adapter.model.bailian;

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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Explicit, paid, one-request smoke test. Excluded from the default Surefire patterns. */
class BailianRealSmokeIT {
    @Test
    void fixedSnapshotReturnsJsonModeOutputAndSanitizedMetadata() throws Exception {
        assertThat(System.getProperty("interview.real-model.enabled")).isEqualTo("true");
        Map<String, String> environment = System.getenv();
        BailianModelConfig config = BailianEnvironmentConfig.from(environment);
        Clock clock = Clock.systemUTC();
        BailianOpenAiModelGateway gateway = new BailianOpenAiModelGateway(config, clock);
        ModelRequest request = new ModelRequest(
                "bailian-real-smoke-v1",
                ProducerRole.ANSWER_EVALUATOR,
                "1.0",
                "bailian-smoke-json-v1",
                config.modelConfigVersion(),
                "Return exactly one JSON object. Do not include Markdown or reasoning.",
                "Return this semantic result as JSON: status is ok. Use only one field named status.",
                64,
                0,
                List.of());

        ModelResponse response = gateway.invokeOnce(request,
                OperationDeadline.after(clock, Duration.ofSeconds(30)));
        JsonNode json = new ObjectMapper().readTree(response.structuredContentJson());

        assertThat(json.isObject()).isTrue();
        assertThat(json.path("status").asText()).isEqualTo("ok");
        assertThat(response.metadata().provider()).isEqualTo("BAILIAN");
        assertThat(response.metadata().region()).isEqualTo(BailianModelConfig.FIXED_REGION);
        assertThat(response.metadata().requestedModel()).isEqualTo(BailianModelConfig.FIXED_MODEL);
        assertThat(response.metadata().responseId()).isNotBlank();
        assertThat(response.metadata().finishReason()).isEqualTo("stop");

        System.out.printf("Bailian smoke passed: provider=%s region=%s model=%s totalTokens=%d%n",
                response.metadata().provider(), response.metadata().region(),
                response.metadata().requestedModel(), response.metadata().tokenUsage().totalTokens());
    }
}

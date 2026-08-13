package com.interviewagent.adapter.model.bailian;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.interviewagent.domain.ProducerRole;
import com.interviewagent.model.gateway.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BailianOpenAiModelGatewayTest {
    private static final String SENTINEL_KEY = "fake-secret-key-must-not-leak";
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsNonThinkingJsonModeRequestAndMapsSafeMetadata() throws Exception {
        List<String> bodies = new CopyOnWriteArrayList<>();
        List<String> authorizations = new CopyOnWriteArrayList<>();
        start(exchange -> {
            bodies.add(readBody(exchange));
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            respond(exchange, 200, success("stop", "{\"contractVersion\":\"1.0\"}"));
        });
        BailianModelConfig config = config(Duration.ofSeconds(2));
        ModelResponse response = new BailianOpenAiModelGateway(config, Clock.systemUTC())
                .invokeOnce(request(), deadline(Duration.ofSeconds(3)));

        JsonNode body = mapper.readTree(bodies.getFirst());
        assertThat(body.path("model").asText()).isEqualTo(BailianModelConfig.FIXED_MODEL);
        assertThat(body.path("temperature").asDouble()).isEqualTo(0.2d);
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(512);
        assertThat(body.path("enable_thinking").asBoolean()).isFalse();
        assertThat(body.path("response_format").path("type").asText()).isEqualTo("json_object");
        assertThat(body.has("top_p")).isFalse();
        assertThat(body.has("max_tokens")).isFalse();
        assertThat(body.path("messages").toString()).contains("JSON");
        assertThat(authorizations).containsExactly("Bearer " + SENTINEL_KEY);
        assertThat(response.structuredContentJson()).isEqualTo("{\"contractVersion\":\"1.0\"}");
        assertThat(response.metadata().provider()).isEqualTo("BAILIAN");
        assertThat(response.metadata().actualModel()).isEqualTo(BailianModelConfig.FIXED_MODEL);
        assertThat(response.metadata().responseId()).isEqualTo("chatcmpl-fake-001");
        assertThat(response.metadata().finishReason()).isEqualTo("stop");
        assertThat(response.metadata().tokenUsage()).isEqualTo(new ModelTokenUsage(11, 7, 18));
        assertThat(response.toString()).doesNotContain(response.structuredContentJson(), SENTINEL_KEY);
        assertThat(config.toString()).doesNotContain(config.apiHost(), SENTINEL_KEY);
    }

    @ParameterizedTest
    @MethodSource("httpErrors")
    void classifiesHttpErrorsAndSdkNeverRetries(int status, String providerCode,
                                                ModelErrorCategory expected) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        start(exchange -> {
            requests.incrementAndGet();
            respond(exchange, status, error(providerCode));
        });
        BailianOpenAiModelGateway gateway = new BailianOpenAiModelGateway(config(Duration.ofSeconds(1)),
                Clock.systemUTC());

        assertThatThrownBy(() -> gateway.invokeOnce(request(), deadline(Duration.ofSeconds(2))))
                .isInstanceOfSatisfying(ModelGatewayException.class, exception -> {
                    assertThat(exception.category()).isEqualTo(expected);
                    assertThat(exception.metadata()).isPresent();
                    assertThat(exception.metadata().orElseThrow().httpStatus()).isEqualTo(status);
                    assertThat(exception.getMessage()).doesNotContain(providerCode, SENTINEL_KEY);
                });
        assertThat(requests).hasValue(1);
    }

    @Test
    void rejectsTruncatedAndEmptyOutputsWithMetadata() throws Exception {
        List<String> responses = new ArrayList<>(List.of(success("length", "{\"partial\":"),
                success("stop", "")));
        start(exchange -> respond(exchange, 200, responses.removeFirst()));
        BailianOpenAiModelGateway gateway = new BailianOpenAiModelGateway(config(Duration.ofSeconds(1)),
                Clock.systemUTC());

        assertThatThrownBy(() -> gateway.invokeOnce(request(), deadline(Duration.ofSeconds(2))))
                .isInstanceOfSatisfying(ModelGatewayException.class,
                        exception -> assertThat(exception.category())
                                .isEqualTo(ModelErrorCategory.MODEL_OUTPUT_TRUNCATED));
        assertThatThrownBy(() -> gateway.invokeOnce(request(), deadline(Duration.ofSeconds(2))))
                .isInstanceOfSatisfying(ModelGatewayException.class,
                        exception -> assertThat(exception.category())
                                .isEqualTo(ModelErrorCategory.INVALID_MODEL_OUTPUT));
    }

    @Test
    void mapsReadTimeoutAndDoesNotIssueRequestAfterExpiredDeadline() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        start(exchange -> {
            requests.incrementAndGet();
            try {
                Thread.sleep(250);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            respond(exchange, 200, success("stop", "{}"));
        });
        BailianOpenAiModelGateway gateway = new BailianOpenAiModelGateway(config(Duration.ofMillis(50)),
                Clock.systemUTC());
        assertThatThrownBy(() -> gateway.invokeOnce(request(), deadline(Duration.ofSeconds(1))))
                .isInstanceOfSatisfying(ModelGatewayException.class,
                        exception -> assertThat(exception.category()).isEqualTo(ModelErrorCategory.MODEL_TIMEOUT));
        assertThat(requests).hasValue(1);

        OperationDeadline expired = OperationDeadline.at(Clock.systemUTC(), Clock.systemUTC().instant());
        assertThatThrownBy(() -> gateway.invokeOnce(request(), expired))
                .isInstanceOfSatisfying(ModelGatewayException.class,
                        exception -> assertThat(exception.category()).isEqualTo(ModelErrorCategory.MODEL_TIMEOUT));
        assertThat(requests).hasValue(1);
    }

    @Test
    void explicitEnvironmentLoaderRequiresConfigWithoutPrintingSecrets() {
        BailianModelConfig config = BailianEnvironmentConfig.from(Map.of(
                BailianEnvironmentConfig.API_KEY_VARIABLE, SENTINEL_KEY,
                BailianEnvironmentConfig.WORKSPACE_VARIABLE, "workspace-test-001"));
        assertThat(config.apiHost()).isEqualTo(
                "https://workspace-test-001.cn-beijing.maas.aliyuncs.com/compatible-mode/v1");
        assertThat(config.toString()).doesNotContain(SENTINEL_KEY, "workspace-test-001");
        assertThatThrownBy(() -> BailianEnvironmentConfig.from(Map.of()))
                .hasMessageContaining(BailianEnvironmentConfig.API_KEY_VARIABLE)
                .hasMessageNotContaining(SENTINEL_KEY);
        assertThatThrownBy(() -> BailianEnvironmentConfig.from(Map.of(
                BailianEnvironmentConfig.API_KEY_VARIABLE, SENTINEL_KEY,
                BailianEnvironmentConfig.WORKSPACE_VARIABLE, "workspace-test-001",
                BailianEnvironmentConfig.API_HOST_VARIABLE,
                "https://other.cn-beijing.maas.aliyuncs.com/compatible-mode/v1")))
                .hasMessageContaining("does not match")
                .hasMessageNotContaining(SENTINEL_KEY);
    }

    static Stream<Arguments> httpErrors() {
        return Stream.of(
                Arguments.of(400, "InvalidParameter", ModelErrorCategory.MODEL_REQUEST_INVALID),
                Arguments.of(401, "InvalidApiKey", ModelErrorCategory.MODEL_AUTH_OR_CONFIG_ERROR),
                Arguments.of(403, "WorkspacePermissionDenied", ModelErrorCategory.MODEL_AUTH_OR_CONFIG_ERROR),
                Arguments.of(429, "Throttling.RateQuota", ModelErrorCategory.MODEL_RATE_LIMITED),
                Arguments.of(429, "Arrearage", ModelErrorCategory.MODEL_ACCOUNT_ERROR),
                Arguments.of(500, "InternalError", ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE),
                Arguments.of(503, "ServiceUnavailable", ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE)
        );
    }

    private ModelRequest request() {
        return new ModelRequest("operation-001", ProducerRole.ANSWER_EVALUATOR, "1.0",
                "prompt-v1", "model-config-v1", "Return exactly one JSON object.",
                "Input JSON: {}", 512, 0, List.of());
    }

    private OperationDeadline deadline(Duration duration) {
        return OperationDeadline.after(Clock.systemUTC(), duration);
    }

    private BailianModelConfig config(Duration timeout) {
        return new BailianModelConfig("http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                SENTINEL_KEY, BailianModelConfig.FIXED_MODEL, BailianModelConfig.FIXED_REGION,
                "fake-host-v1", "model-config-v1", 0.2d, timeout);
    }

    private void start(ExchangeHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try {
                handler.handle(exchange);
            } finally {
                exchange.close();
            }
        });
        server.start();
    }

    private String success(String finishReason, String content) throws IOException {
        return mapper.writeValueAsString(Map.of(
                "id", "chatcmpl-fake-001",
                "object", "chat.completion",
                "created", 1_700_000_000,
                "model", BailianModelConfig.FIXED_MODEL,
                "choices", List.of(Map.of(
                        "index", 0,
                        "message", Map.of("role", "assistant", "content", content),
                        "finish_reason", finishReason
                )),
                "usage", Map.of("prompt_tokens", 11, "completion_tokens", 7, "total_tokens", 18)
        ));
    }

    private String error(String code) throws IOException {
        return mapper.writeValueAsString(Map.of("error", Map.of(
                "message", "provider detail must remain private",
                "type", "provider_error", "code", code)));
    }

    private String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
        } catch (IOException ignored) {
            // Expected when the timeout test closes the client connection before the delayed response.
        }
    }

    @FunctionalInterface
    private interface ExchangeHandler {
        void handle(HttpExchange exchange) throws IOException;
    }
}

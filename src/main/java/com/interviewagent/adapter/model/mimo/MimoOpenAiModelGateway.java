package com.interviewagent.adapter.model.mimo;

import com.interviewagent.model.gateway.ModelErrorCategory;
import com.interviewagent.model.gateway.ModelGateway;
import com.interviewagent.model.gateway.ModelGatewayException;
import com.interviewagent.model.gateway.ModelInvocationMetadata;
import com.interviewagent.model.gateway.ModelRequest;
import com.interviewagent.model.gateway.ModelResponse;
import com.interviewagent.model.gateway.ModelTokenUsage;
import com.interviewagent.model.gateway.OperationDeadline;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonValue;
import com.openai.core.LogLevel;
import com.openai.core.RequestOptions;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIInvalidDataException;
import com.openai.errors.OpenAIServiceException;
import com.openai.models.ResponseFormatJsonObject;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.completions.CompletionUsage;

import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/** Xiaomi MiMo OpenAI-compatible adapter. Every invocation performs exactly one SDK request. */
public final class MimoOpenAiModelGateway implements ModelGateway {
    private final OpenAIClient client;
    private final MimoModelConfig config;
    private final Clock clock;

    public MimoOpenAiModelGateway(MimoModelConfig config, Clock clock) {
        this(buildClient(config), config, clock);
    }

    MimoOpenAiModelGateway(OpenAIClient client, MimoModelConfig config, Clock clock) {
        this.client = client;
        this.config = config;
        this.clock = clock;
    }

    @Override
    public ModelResponse invokeOnce(ModelRequest request, OperationDeadline deadline) {
        Instant startedAt = clock.instant();
        Duration timeout = deadline.boundedAttemptTimeout(config.preferredRequestTimeout(), Duration.ZERO);
        if (timeout.isZero()) {
            throw failure(ModelErrorCategory.MODEL_TIMEOUT, "model operation deadline expired", request,
                    startedAt, timeout, null, null);
        }
        try {
            ChatCompletion completion = client.chat().completions().create(params(request),
                    RequestOptions.builder().timeout(timeout).build());
            return mapResponse(request, completion, startedAt, timeout);
        } catch (OpenAIServiceException exception) {
            String code = safeProviderCode(exception.code().orElse(null));
            throw failure(classify(exception.statusCode(), code), "MiMo request failed", request,
                    startedAt, timeout, exception.statusCode(), code);
        } catch (OpenAIIoException exception) {
            ModelErrorCategory category = causedByTimeout(exception)
                    ? ModelErrorCategory.MODEL_TIMEOUT : ModelErrorCategory.MODEL_NETWORK_ERROR;
            throw failure(category, "MiMo transport failed", request, startedAt, timeout, null, null);
        } catch (OpenAIInvalidDataException exception) {
            throw failure(ModelErrorCategory.INVALID_MODEL_OUTPUT, "MiMo response could not be decoded",
                    request, startedAt, timeout, 200, null);
        }
    }

    private ChatCompletionCreateParams params(ModelRequest request) {
        return ChatCompletionCreateParams.builder()
                .model(config.model())
                .addSystemMessage(request.systemPrompt())
                .addUserMessage(request.userPrompt())
                .temperature(config.temperature())
                .maxCompletionTokens(request.maxCompletionTokens())
                .responseFormat(ResponseFormatJsonObject.builder().build())
                .putAdditionalBodyProperty("thinking", JsonValue.from(java.util.Map.of("type", "disabled")))
                .build();
    }

    private ModelResponse mapResponse(ModelRequest request, ChatCompletion completion, Instant startedAt,
                                      Duration timeout) {
        if (completion.choices().size() != 1) {
            throw failure(ModelErrorCategory.INVALID_MODEL_OUTPUT, "MiMo returned an invalid choice count",
                    request, startedAt, timeout, 200, null);
        }
        ChatCompletion.Choice choice = completion.choices().getFirst();
        String finishReason = choice.finishReason().asString();
        ModelInvocationMetadata metadata = metadata(request, startedAt, clock.instant(), timeout, 200, null,
                completion.id(), completion.model(), finishReason, tokenUsage(completion));
        if (choice.finishReason().known() == ChatCompletion.Choice.FinishReason.Known.LENGTH) {
            throw new ModelGatewayException(ModelErrorCategory.MODEL_OUTPUT_TRUNCATED,
                    "MiMo output was truncated", null, metadata);
        }
        if (choice.finishReason().known() != ChatCompletion.Choice.FinishReason.Known.STOP) {
            throw new ModelGatewayException(ModelErrorCategory.INVALID_MODEL_OUTPUT,
                    "MiMo output did not finish normally", null, metadata);
        }
        String content = choice.message().content().orElse("");
        if (content.isBlank()) {
            throw new ModelGatewayException(ModelErrorCategory.INVALID_MODEL_OUTPUT,
                    "MiMo returned empty structured content", null, metadata);
        }
        return new ModelResponse(content, metadata);
    }

    private ModelTokenUsage tokenUsage(ChatCompletion completion) {
        return completion.usage().map(this::tokenUsage).orElse(ModelTokenUsage.UNKNOWN);
    }

    private ModelTokenUsage tokenUsage(CompletionUsage usage) {
        return new ModelTokenUsage(Math.toIntExact(usage.promptTokens()),
                Math.toIntExact(usage.completionTokens()), Math.toIntExact(usage.totalTokens()));
    }

    private ModelGatewayException failure(ModelErrorCategory category, String safeMessage, ModelRequest request,
                                          Instant startedAt, Duration timeout, Integer status, String providerCode) {
        ModelInvocationMetadata metadata = metadata(request, startedAt, clock.instant(), timeout, status, providerCode,
                null, null, null, ModelTokenUsage.UNKNOWN);
        // Do not retain provider exceptions: their response bodies can include user input or provider-only details.
        return new ModelGatewayException(category, safeMessage, null, metadata);
    }

    private ModelInvocationMetadata metadata(ModelRequest request, Instant startedAt, Instant completedAt,
                                               Duration timeout, Integer status, String providerCode, String responseId,
                                               String actualModel, String finishReason, ModelTokenUsage usage) {
        return new ModelInvocationMetadata("MIMO", "global", config.baseUrlConfigVersion(),
                config.model(), actualModel, request.modelConfigVersion(), request.promptVersion(),
                request.contractVersion(), responseId, finishReason, usage, startedAt, completedAt,
                request.attemptIndex(), status, providerCode, promptSha256(request), "JSON_OBJECT", true,
                config.temperature(), timeout.isZero() ? null : timeout.toMillis());
    }

    /** Hashes the exact prompt pair without retaining any prompt or candidate content. */
    private String promptSha256(ModelRequest request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(request.systemPrompt().getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(request.userPrompt().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private ModelErrorCategory classify(int status, String code) {
        if (status == 400) {
            return ModelErrorCategory.MODEL_REQUEST_INVALID;
        }
        if (status == 401 || status == 403) {
            return ModelErrorCategory.MODEL_AUTH_OR_CONFIG_ERROR;
        }
        if (status == 402) {
            return ModelErrorCategory.MODEL_ACCOUNT_ERROR;
        }
        if (status == 429) {
            String normalized = code == null ? "" : code.toLowerCase(Locale.ROOT);
            if (normalized.contains("insufficient") || normalized.contains("balance")
                    || normalized.contains("quota") || normalized.contains("account")) {
                return ModelErrorCategory.MODEL_ACCOUNT_ERROR;
            }
            return ModelErrorCategory.MODEL_RATE_LIMITED;
        }
        if (status >= 500) {
            return ModelErrorCategory.MODEL_PROVIDER_UNAVAILABLE;
        }
        return ModelErrorCategory.MODEL_REQUEST_INVALID;
    }

    private boolean causedByTimeout(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SocketTimeoutException || current instanceof InterruptedIOException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static String safeProviderCode(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return code.matches("[A-Za-z0-9._-]{1,80}") ? code : "REDACTED";
    }

    private static OpenAIClient buildClient(MimoModelConfig config) {
        return OpenAIOkHttpClient.builder()
                .apiKey(config.apiKey())
                .baseUrl(config.apiHost())
                .maxRetries(0)
                .timeout(config.preferredRequestTimeout())
                .logLevel(LogLevel.OFF)
                .build();
    }
}

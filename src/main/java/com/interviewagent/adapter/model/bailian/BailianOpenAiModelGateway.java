package com.interviewagent.adapter.model.bailian;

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
import com.interviewagent.model.gateway.*;

import java.net.SocketTimeoutException;
import java.io.InterruptedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

/** Alibaba Bailian OpenAI-compatible adapter. Every invocation performs exactly one SDK request. */
public final class BailianOpenAiModelGateway implements ModelGateway {
    private final OpenAIClient client;
    private final BailianModelConfig config;
    private final Clock clock;

    public BailianOpenAiModelGateway(BailianModelConfig config, Clock clock) {
        this(buildClient(config), config, clock);
    }

    BailianOpenAiModelGateway(OpenAIClient client, BailianModelConfig config, Clock clock) {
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
                    startedAt, null, null, null);
        }
        try {
            ChatCompletion completion = client.chat().completions().create(params(request),
                    RequestOptions.builder().timeout(timeout).build());
            return mapResponse(request, completion, startedAt);
        } catch (OpenAIServiceException exception) {
            String code = exception.code().orElse(null);
            throw failure(classify(exception.statusCode(), code), "Bailian request failed", request,
                    startedAt, exception.statusCode(), code, exception);
        } catch (OpenAIIoException exception) {
            ModelErrorCategory category = causedByTimeout(exception)
                    ? ModelErrorCategory.MODEL_TIMEOUT : ModelErrorCategory.MODEL_NETWORK_ERROR;
            throw failure(category, "Bailian transport failed", request, startedAt, null, null, exception);
        } catch (OpenAIInvalidDataException exception) {
            throw failure(ModelErrorCategory.INVALID_MODEL_OUTPUT, "Bailian response could not be decoded",
                    request, startedAt, 200, null, exception);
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
                .putAdditionalBodyProperty("enable_thinking", JsonValue.from(false))
                .build();
    }

    private ModelResponse mapResponse(ModelRequest request, ChatCompletion completion, Instant startedAt) {
        if (completion.choices().size() != 1) {
            throw failure(ModelErrorCategory.INVALID_MODEL_OUTPUT, "Bailian returned an invalid choice count",
                    request, startedAt, 200, null, null);
        }
        ChatCompletion.Choice choice = completion.choices().getFirst();
        String finishReason = choice.finishReason().asString();
        ModelInvocationMetadata metadata = metadata(request, startedAt, clock.instant(), 200, null,
                completion.id(), completion.model(), finishReason, tokenUsage(completion));
        if (choice.finishReason().known() == ChatCompletion.Choice.FinishReason.Known.LENGTH) {
            throw new ModelGatewayException(ModelErrorCategory.MODEL_OUTPUT_TRUNCATED,
                    "Bailian output was truncated", null, metadata);
        }
        if (choice.finishReason().known() != ChatCompletion.Choice.FinishReason.Known.STOP) {
            throw new ModelGatewayException(ModelErrorCategory.INVALID_MODEL_OUTPUT,
                    "Bailian output did not finish normally", null, metadata);
        }
        String content = choice.message().content().orElse("");
        if (content.isBlank()) {
            throw new ModelGatewayException(ModelErrorCategory.INVALID_MODEL_OUTPUT,
                    "Bailian returned empty structured content", null, metadata);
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
                                          Instant startedAt, Integer status, String providerCode, Throwable cause) {
        ModelInvocationMetadata metadata = metadata(request, startedAt, clock.instant(), status, providerCode,
                null, null, null, ModelTokenUsage.UNKNOWN);
        return new ModelGatewayException(category, safeMessage, cause, metadata);
    }

    private ModelInvocationMetadata metadata(ModelRequest request, Instant startedAt, Instant completedAt,
                                               Integer status, String providerCode, String responseId,
                                               String actualModel, String finishReason, ModelTokenUsage usage) {
        return new ModelInvocationMetadata("BAILIAN", config.region(), config.baseUrlConfigVersion(),
                config.model(), actualModel, request.modelConfigVersion(), request.promptVersion(),
                request.contractVersion(), responseId, finishReason, usage, startedAt, completedAt,
                request.attemptIndex(), status, providerCode);
    }

    private ModelErrorCategory classify(int status, String code) {
        if (status == 400) {
            return ModelErrorCategory.MODEL_REQUEST_INVALID;
        }
        if (status == 401 || status == 403) {
            return ModelErrorCategory.MODEL_AUTH_OR_CONFIG_ERROR;
        }
        if (status == 429) {
            String normalized = code == null ? "" : code.toLowerCase(Locale.ROOT);
            if (normalized.contains("arrearage") || normalized.contains("unpurchased")
                    || normalized.contains("insufficient") || normalized.contains("freetieronly")
                    || normalized.contains("accountnotactivated")) {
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

    private static OpenAIClient buildClient(BailianModelConfig config) {
        return OpenAIOkHttpClient.builder()
                .apiKey(config.apiKey())
                .baseUrl(config.apiHost())
                .maxRetries(0)
                .timeout(config.preferredRequestTimeout())
                .logLevel(LogLevel.OFF)
                .build();
    }
}

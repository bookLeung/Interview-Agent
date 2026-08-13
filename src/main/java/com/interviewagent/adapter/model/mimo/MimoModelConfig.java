package com.interviewagent.adapter.model.mimo;

import java.net.URI;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/** Immutable, secret-safe configuration for the fixed MiMo I5 v2 model snapshot. */
public record MimoModelConfig(
        String apiHost,
        String apiKey,
        String model,
        String baseUrlConfigVersion,
        String modelConfigVersion,
        double temperature,
        Duration preferredRequestTimeout
) {
    public static final String FIXED_MODEL = "mimo-v2.5";
    public static final String DEFAULT_API_HOST = "https://api.xiaomimimo.com/v1";

    public MimoModelConfig {
        apiHost = requireText(apiHost, "apiHost");
        apiKey = requireText(apiKey, "apiKey");
        model = requireText(model, "model");
        baseUrlConfigVersion = requireText(baseUrlConfigVersion, "baseUrlConfigVersion");
        modelConfigVersion = requireText(modelConfigVersion, "modelConfigVersion");
        preferredRequestTimeout = Objects.requireNonNull(preferredRequestTimeout, "preferredRequestTimeout");
        if (!FIXED_MODEL.equals(model)) {
            throw new IllegalArgumentException("I5 v2 requires the fixed mimo-v2.5 model");
        }
        if (temperature != 0.2d) {
            throw new IllegalArgumentException("I5 v2 baseline temperature must be 0.2");
        }
        if (preferredRequestTimeout.isZero() || preferredRequestTimeout.isNegative()) {
            throw new IllegalArgumentException("preferredRequestTimeout must be positive");
        }
        URI uri = URI.create(apiHost);
        boolean secure = "https".equalsIgnoreCase(uri.getScheme());
        boolean loopback = "http".equalsIgnoreCase(uri.getScheme())
                && ("127.0.0.1".equals(uri.getHost()) || "localhost".equalsIgnoreCase(uri.getHost()));
        if ((!secure && !loopback) || uri.getUserInfo() != null || uri.getQuery() != null) {
            throw new IllegalArgumentException("apiHost must be HTTPS, except loopback Fake HTTP tests");
        }
        if (!loopback && (uri.getHost() == null || !isOfficialHost(uri.getHost())
                || !"/v1".equals(uri.getPath().replaceFirst("/$", "")))) {
            throw new IllegalArgumentException("I5 v2 apiHost must use an approved MiMo OpenAI-compatible /v1 URL");
        }
    }

    public static MimoModelConfig baseline(String apiHost, String apiKey) {
        return new MimoModelConfig(apiHost, apiKey, FIXED_MODEL,
                "mimo-openai-compatible-v1", "mimo-v2.5-json-nonthinking-v1",
                0.2d, Duration.ofSeconds(20));
    }

    @Override
    public String toString() {
        return "MimoModelConfig[apiHost=<redacted>, apiKey=<redacted>, model=" + model
                + ", baseUrlConfigVersion=" + baseUrlConfigVersion
                + ", modelConfigVersion=" + modelConfigVersion + ", temperature=" + temperature
                + ", preferredRequestTimeout=" + preferredRequestTimeout + ']';
    }

    private static String requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static boolean isOfficialHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        return "api.xiaomimimo.com".equals(normalized)
                || "token-plan-cn.xiaomimimo.com".equals(normalized);
    }
}

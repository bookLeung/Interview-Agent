package com.interviewagent.adapter.model.bailian;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

public record BailianModelConfig(
        String apiHost,
        String apiKey,
        String model,
        String region,
        String baseUrlConfigVersion,
        String modelConfigVersion,
        double temperature,
        Duration preferredRequestTimeout
) {
    public static final String FIXED_MODEL = "qwen3.7-plus-2026-05-26";
    public static final String FIXED_REGION = "cn-beijing";

    public BailianModelConfig {
        apiHost = requireText(apiHost, "apiHost");
        apiKey = requireText(apiKey, "apiKey");
        model = requireText(model, "model");
        region = requireText(region, "region");
        baseUrlConfigVersion = requireText(baseUrlConfigVersion, "baseUrlConfigVersion");
        modelConfigVersion = requireText(modelConfigVersion, "modelConfigVersion");
        preferredRequestTimeout = Objects.requireNonNull(preferredRequestTimeout, "preferredRequestTimeout");
        if (!FIXED_MODEL.equals(model)) {
            throw new IllegalArgumentException("I3 requires the fixed qwen3.7-plus-2026-05-26 snapshot");
        }
        if (!FIXED_REGION.equals(region)) {
            throw new IllegalArgumentException("I3 requires the cn-beijing region");
        }
        if (temperature != 0.2d) {
            throw new IllegalArgumentException("I3 baseline temperature must be 0.2");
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
        if (!loopback) {
            String path = uri.getPath() == null ? "" : uri.getPath().replaceFirst("/$", "");
            if (uri.getHost() == null
                    || !uri.getHost().toLowerCase(java.util.Locale.ROOT)
                    .endsWith(".cn-beijing.maas.aliyuncs.com")
                    || !"/compatible-mode/v1".equals(path)) {
                throw new IllegalArgumentException(
                        "I3 apiHost must be a cn-beijing workspace compatible-mode/v1 URL");
            }
        }
    }

    public static BailianModelConfig baseline(String apiHost, String apiKey) {
        return new BailianModelConfig(apiHost, apiKey, FIXED_MODEL, FIXED_REGION,
                "bailian-beijing-workspace-v1", "qwen37-plus-nonthinking-json-v1",
                0.2d, Duration.ofSeconds(20));
    }

    @Override
    public String toString() {
        return "BailianModelConfig[apiHost=<redacted>, apiKey=<redacted>, model=" + model
                + ", region=" + region + ", baseUrlConfigVersion=" + baseUrlConfigVersion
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
}

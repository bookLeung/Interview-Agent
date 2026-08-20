package com.interviewagent.adapter.model.mimo;

import java.util.Map;

/** Explicit real-profile configuration loader. Default application and tests never call this class. */
public final class MimoEnvironmentConfig {
    public static final String API_KEY_VARIABLE = "MIMO_API_KEY";
    public static final String API_BASE_URL_VARIABLE = "MIMO_API_BASE_URL";

    private MimoEnvironmentConfig() {
    }

    /** 仅供显式选择 mimo 运行模式时调用；默认应用路径不会进入此方法。 */
    public static MimoModelConfig fromProcessEnvironment() {
        return from(System.getenv());
    }

    public static MimoModelConfig from(Map<String, String> environment) {
        String apiKey = required(environment, API_KEY_VARIABLE);
        String host = environment.get(API_BASE_URL_VARIABLE);
        if (host == null || host.isBlank()) {
            host = MimoModelConfig.DEFAULT_API_HOST;
        }
        return MimoModelConfig.baseline(host, apiKey);
    }

    private static String required(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("missing required real-mimo configuration: " + name);
        }
        return value;
    }
}

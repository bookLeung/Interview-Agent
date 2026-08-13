package com.interviewagent.adapter.model.bailian;

import java.util.Map;
import java.net.URI;

/** Explicit real-profile configuration loader. Default application and tests never call this class. */
public final class BailianEnvironmentConfig {
    public static final String API_KEY_VARIABLE = "DASHSCOPE_API_KEY";
    public static final String API_HOST_VARIABLE = "BAILIAN_API_HOST";
    public static final String WORKSPACE_VARIABLE = "BAILIAN_WORKSPACE_ID";

    private BailianEnvironmentConfig() {
    }

    public static BailianModelConfig from(Map<String, String> environment) {
        String apiKey = required(environment, API_KEY_VARIABLE);
        String workspaceId = required(environment, WORKSPACE_VARIABLE);
        String host = environment.get(API_HOST_VARIABLE);
        if (host == null || host.isBlank()) {
            host = "https://" + workspaceId + ".cn-beijing.maas.aliyuncs.com/compatible-mode/v1";
        } else {
            String expectedHost = workspaceId + ".cn-beijing.maas.aliyuncs.com";
            if (!expectedHost.equalsIgnoreCase(URI.create(host).getHost())) {
                throw new IllegalStateException("BAILIAN_API_HOST does not match BAILIAN_WORKSPACE_ID in cn-beijing");
            }
        }
        return BailianModelConfig.baseline(host, apiKey);
    }

    private static String required(Map<String, String> environment, String name) {
        String value = environment.get(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("missing required real-bailian configuration: " + name);
        }
        return value;
    }
}

package com.interviewagent;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultTestIsolationTest {
    @Test
    void defaultSuiteDisablesRealModelAndOnlyExplicitProviderConfigCanReadProcessEnvironment() throws Exception {
        assertThat(System.getProperty("interview.real-model.enabled")).isEqualTo("false");
        try (var files = Files.walk(Path.of("src/main/java"))) {
            assertThat(files.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".java"))
                    .filter(path -> !path.endsWith(Path.of("adapter", "model", "mimo", "MimoEnvironmentConfig.java")))
                    .map(this::readUnchecked)
                    .noneMatch(text -> text.contains("System.getenv")))
                    .isTrue();
        }
    }

    private String readUnchecked(Path path) {
        try {
            return Files.readString(path);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }
}

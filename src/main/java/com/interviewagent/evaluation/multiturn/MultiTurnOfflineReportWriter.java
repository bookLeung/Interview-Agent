package com.interviewagent.evaluation.multiturn;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** 原子写出不含回答正文和内部考察信息的结构化离线报告。 */
public final class MultiTurnOfflineReportWriter {
    private final ObjectMapper objectMapper;

    public MultiTurnOfflineReportWriter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Path write(Path directory, MultiTurnOfflineReport report) throws IOException {
        Files.createDirectories(directory);
        Path target = directory.resolve("multi-turn-offline-report.json");
        Path temporary = Files.createTempFile(directory, "multi-turn-offline-report-", ".tmp");
        try {
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), report);
            try {
                return Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                return Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}

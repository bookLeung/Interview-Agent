package com.interviewagent.evaluation.multiturn;

import java.util.List;

/** 多轮离线验收脚本的只读映射；脚本文本不会写入运行报告。 */
public record MultiTurnScript(
        String scriptVersion,
        String scriptStatus,
        String contractVersion,
        String scriptId,
        String title,
        String syntheticResumeRef,
        String planRef,
        List<String> coverage,
        List<Step> steps
) {
    public record Step(int step, int topicOrder, String questionKind, String answer,
                       List<String> expectedAllowedActions, String preferredAction,
                       String expectedDifficultyAfter, String notes) {
    }
}

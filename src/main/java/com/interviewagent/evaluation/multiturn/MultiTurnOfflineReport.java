package com.interviewagent.evaluation.multiturn;

import java.util.List;

/**
 * 离线多轮验收报告。engineeringFailures 只记录工程约束问题；
 * modelEffectFindings 只记录模型/脚本输出和人工预期的差异，二者不得混用。
 */
public record MultiTurnOfflineReport(
        String reportVersion,
        String runId,
        String executionMode,
        List<ScriptReport> scripts,
        List<String> engineeringFailures,
        List<String> modelEffectFindings
) {
    public record ScriptReport(String scriptId, String scriptVersion, boolean passed,
                               List<StepReport> steps, TerminalReport terminal) {
    }

    public record StepReport(int step, String actualAction, String actualDifficultyAfter,
                             boolean stateProgressed, boolean questionBundleFrozen,
                             boolean recoveryConsistent, boolean expectationMatched) {
    }

    public record TerminalReport(String phase, String endReason, int publishedQuestionCount,
                                 boolean terminalProjectionPresent) {
    }
}

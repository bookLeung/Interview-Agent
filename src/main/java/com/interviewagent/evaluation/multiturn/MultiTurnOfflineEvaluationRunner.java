package com.interviewagent.evaluation.multiturn;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/** 以 scripted adapter 驱动 I6 的多轮离线验收编排，不调用网络或读取密钥。 */
public final class MultiTurnOfflineEvaluationRunner {
    public MultiTurnOfflineReport run(String runId, List<MultiTurnScript> scripts,
                                      Function<MultiTurnScript, MultiTurnOfflineSession> sessionFactory) {
        Objects.requireNonNull(runId, "runId");
        Objects.requireNonNull(scripts, "scripts");
        Objects.requireNonNull(sessionFactory, "sessionFactory");
        List<MultiTurnOfflineReport.ScriptReport> reports = new ArrayList<>();
        List<String> engineeringFailures = new ArrayList<>();
        List<String> modelEffectFindings = new ArrayList<>();
        for (MultiTurnScript script : scripts) {
            reports.add(runScript(script, sessionFactory.apply(script), engineeringFailures, modelEffectFindings));
        }
        return new MultiTurnOfflineReport("1.0", runId, "SCRIPTED_OFFLINE", List.copyOf(reports),
                List.copyOf(engineeringFailures), List.copyOf(modelEffectFindings));
    }

    private MultiTurnOfflineReport.ScriptReport runScript(MultiTurnScript script, MultiTurnOfflineSession session,
                                                            List<String> engineeringFailures,
                                                            List<String> modelEffectFindings) {
        if (!"EXECUTABLE".equals(script.scriptStatus())) {
            throw new IllegalArgumentException("multi-turn script is not executable: " + script.scriptId());
        }
        List<MultiTurnOfflineReport.StepReport> steps = new ArrayList<>();
        boolean passed = true;
        try {
            session.start();
            for (MultiTurnScript.Step step : script.steps()) {
                session.alignTo(step.topicOrder(), step.questionKind());
                MultiTurnOfflineSession.StepActual actual = session.submit(step.answer());
                MultiTurnOfflineSession.RecoveryActual recovery = session.recover();
                // 切题后的难度来自下一个已冻结主题的初始计划，而不是前一题的难度轨迹。
                // 脚本仍保留其历史 expectedDifficultyAfter 字段；它只约束续问路径。
                boolean expected = step.expectedAllowedActions().contains(actual.action())
                        && ("SWITCH_TOPIC".equals(actual.action())
                        || step.expectedDifficultyAfter().equals(actual.difficultyAfter()));
                boolean engineeringOk = actual.stateProgressed() && actual.questionBundleFrozen()
                        && recovery.consistent();
                if (!expected) {
                    modelEffectFindings.add(script.scriptId() + "#" + step.step()
                            + ": expected decision contract was not met (actual=" + actual.action() + ")");
                }
                if (!engineeringOk) {
                    engineeringFailures.add(script.scriptId() + "#" + step.step()
                            + ": I6 state, frozen bundle, or recovery invariant failed");
                }
                passed &= expected && engineeringOk;
                steps.add(new MultiTurnOfflineReport.StepReport(step.step(), actual.action(),
                        actual.difficultyAfter(), actual.stateProgressed(), actual.questionBundleFrozen(),
                        recovery.consistent(), expected));
            }
            MultiTurnOfflineSession.TerminalActual terminal = session.terminate();
            if (!terminal.terminalProjectionPresent()) {
                passed = false;
                engineeringFailures.add(script.scriptId() + ": missing terminal projection");
            }
            return new MultiTurnOfflineReport.ScriptReport(script.scriptId(), script.scriptVersion(), passed,
                    List.copyOf(steps), new MultiTurnOfflineReport.TerminalReport(terminal.phase(),
                    terminal.endReason(), terminal.publishedQuestionCount(), terminal.terminalProjectionPresent()));
        } catch (RuntimeException exception) {
            engineeringFailures.add(script.scriptId() + ": " + exception.getClass().getSimpleName());
            return new MultiTurnOfflineReport.ScriptReport(script.scriptId(), script.scriptVersion(), false,
                    List.copyOf(steps), null);
        }
    }
}

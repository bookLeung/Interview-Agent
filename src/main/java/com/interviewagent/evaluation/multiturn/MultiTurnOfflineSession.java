package com.interviewagent.evaluation.multiturn;

/** I6 的离线适配层，刻意不暴露简历、答案、考察标准或模型原文。 */
public interface MultiTurnOfflineSession {
    void start();

    /** 将场次推进到脚本要求的题目位置；预置推进必须同样经过 I6 命令链。 */
    void alignTo(int topicOrder, String questionKind);

    StepActual submit(String answer);

    /** 重新读取并校验持久化状态、审计链和当前冻结题包。 */
    RecoveryActual recover();

    TerminalActual terminate();

    record StepActual(String action, String difficultyAfter, boolean stateProgressed,
                      boolean questionBundleFrozen) {
    }

    record RecoveryActual(boolean consistent) {
    }

    record TerminalActual(String phase, String endReason, int publishedQuestionCount,
                          boolean terminalProjectionPresent) {
    }
}

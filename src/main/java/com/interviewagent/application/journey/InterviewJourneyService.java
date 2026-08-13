package com.interviewagent.application.journey;

import com.interviewagent.application.InterviewCommandResult;
import com.interviewagent.application.InterviewCommands;
import com.interviewagent.application.PersistentInterviewApplicationService;
import com.interviewagent.application.preparation.PersistentInterviewPreparationService;
import com.interviewagent.application.preparation.PreparationCommandResult;
import com.interviewagent.application.preparation.PreparationCommands;
import com.interviewagent.domain.InterviewSession;
import com.interviewagent.domain.InterviewEndReason;
import com.interviewagent.domain.QuestionKind;
import com.interviewagent.domain.SessionStatus;
import com.interviewagent.domain.TopicProgress;
import com.interviewagent.domain.TopicOutcome;
import com.interviewagent.domain.TurnRecord;
import com.interviewagent.audit.AuditEventContract;
import com.interviewagent.audit.AuditEventType;
import com.interviewagent.persistence.InterviewRecoveryService;
import com.interviewagent.persistence.JdbcInterviewStore;
import com.interviewagent.persistence.PreparationWork;
import com.interviewagent.persistence.RecoveredInterview;
import com.interviewagent.persistence.TurnWork;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * 连接 I4 准备流程和 I5 轮次推进的 I6 应用门面。所有写入均委托给既有服务，不能绕过冻结的
 * QuestionBundle、确定性决策、租约、幂等、审计事件或恢复校验。
 */
public final class InterviewJourneyService {
    private final PersistentInterviewPreparationService preparation;
    private final PersistentInterviewApplicationService interview;
    private final InterviewRecoveryService recovery;
    private final JdbcInterviewStore store;

    public InterviewJourneyService(PersistentInterviewPreparationService preparation,
                                   PersistentInterviewApplicationService interview,
                                   InterviewRecoveryService recovery,
                                   JdbcInterviewStore store) {
        this.preparation = Objects.requireNonNull(preparation, "preparation");
        this.interview = Objects.requireNonNull(interview, "interview");
        this.recovery = Objects.requireNonNull(recovery, "recovery");
        this.store = Objects.requireNonNull(store, "store");
    }

    public InterviewJourney create(InterviewJourneyCommands.Create command) {
        PreparationCommandResult result = preparation.create(new PreparationCommands.CreateInterview(
                command.sessionId(), command.resumeText(), command.jdText(), command.idempotencyKey()));
        return project(result.session().sessionId());
    }

    public InterviewJourney start(InterviewJourneyCommands.Start command) {
        InterviewCommandResult result = interview.start(new InterviewCommands.Start(
                command.sessionId(), command.expectedSessionVersion(), command.idempotencyKey()));
        return project(result.session().sessionId());
    }

    public InterviewJourney submitAnswer(InterviewJourneyCommands.SubmitAnswer command) {
        InterviewCommandResult result = interview.submitAnswer(new InterviewCommands.SubmitAnswer(
                command.sessionId(), command.expectedSessionVersion(), command.questionId(), command.answerId(),
                command.answerText(), command.idempotencyKey()));
        return project(result.session().sessionId());
    }

    public InterviewJourney skipQuestion(InterviewJourneyCommands.SkipQuestion command) {
        InterviewCommandResult result = interview.skipQuestion(new InterviewCommands.SkipQuestion(
                command.sessionId(), command.expectedSessionVersion(), command.questionId(), command.answerId(),
                command.idempotencyKey()));
        return project(result.session().sessionId());
    }

    public InterviewJourney retryPreparation(InterviewJourneyCommands.RetryPreparation command) {
        PreparationCommandResult result = preparation.retry(new PreparationCommands.RetryPreparation(
                command.sessionId(), command.expectedSessionVersion(), command.workId(), command.idempotencyKey()));
        return project(result.session().sessionId());
    }

    public InterviewJourney retryTurn(InterviewJourneyCommands.RetryTurn command) {
        InterviewCommandResult result = interview.retryTurn(new InterviewCommands.RetryTurn(
                command.sessionId(), command.expectedSessionVersion(), command.workId(), command.idempotencyKey()));
        return project(result.session().sessionId());
    }

    public InterviewJourney terminate(InterviewJourneyCommands.Terminate command) {
        InterviewCommandResult result = interview.terminate(new InterviewCommands.Terminate(
                command.sessionId(), command.expectedSessionVersion(), command.idempotencyKey()));
        return project(result.session().sessionId());
    }

    /** 重新校验持久化状态，并安全暴露可恢复的准确检查点。 */
    public InterviewJourney current(String sessionId) {
        return project(sessionId);
    }

    private InterviewJourney project(String sessionId) {
        RecoveredInterview recovered = recovery.recover(sessionId);
        InterviewSession session = recovered.session();
        PreparationWork preparationWork = recovered.activePreparationWork();
        TurnWork turnWork = recovered.activeWork();
        String workId = preparationWork != null ? preparationWork.workId() : turnWork == null ? null : turnWork.workId();
        JourneyFailure failure = failure(preparationWork, turnWork, session);
        InterviewTerminalResult terminal = terminal(session, store.listAuditEvents(sessionId));
        return new InterviewJourney(session,
                store.findPreparationContext(sessionId).map(context -> context.resumeProfile()).orElse(null),
                phase(session, turnWork), workId, failure, terminal);
    }

    private static InterviewJourneyPhase phase(InterviewSession session, TurnWork turnWork) {
        return switch (session.sessionStatus()) {
            case PREPARING -> InterviewJourneyPhase.PREPARING;
            case READY -> InterviewJourneyPhase.READY_TO_START;
            case IN_PROGRESS -> turnWork == null ? InterviewJourneyPhase.AWAITING_ANSWER
                    : InterviewJourneyPhase.PROCESSING_TURN;
            case COMPLETED -> InterviewJourneyPhase.COMPLETED;
            case TERMINATED -> InterviewJourneyPhase.TERMINATED;
            case FAILED -> InterviewJourneyPhase.FAILED;
        };
    }

    private static JourneyFailure failure(PreparationWork preparationWork, TurnWork turnWork,
                                          InterviewSession session) {
        if (preparationWork != null && preparationWork.lastErrorCategory() != null) {
            return new JourneyFailure("PREPARATION", preparationWork.lastErrorCategory(), true,
                    preparationWork.workId());
        }
        if (turnWork != null && turnWork.lastErrorCategory() != null) {
            return new JourneyFailure("TURN", turnWork.lastErrorCategory(), true, turnWork.workId());
        }
        if (session.sessionStatus() == SessionStatus.FAILED) {
            return new JourneyFailure("INTERVIEW", "SYSTEM_FAILURE", false, null);
        }
        return null;
    }

    private static InterviewTerminalResult terminal(InterviewSession session, List<AuditEventContract> auditEvents) {
        if (!session.terminal()) {
            return null;
        }
        List<TopicOutcome> outcomes = session.topics().stream()
                .map(progress -> progress.outcome()).filter(Objects::nonNull).toList();
        return new InterviewTerminalResult(session.endReason(), session.totalQuestionCount(), outcomes,
                review(session, auditEvents));
    }

    private static InterviewReview review(InterviewSession session, List<AuditEventContract> auditEvents) {
        List<TurnRecord> turns = session.turns();
        List<InterviewReviewTopic> topics = session.topics().stream()
                .filter(TopicProgress::started)
                .map(topic -> reviewTopic(topic, turns, session.currentQuestion(), session.pendingAnswer()))
                .toList();
        long mainQuestions = turns.stream().map(TurnRecord::question)
                .filter(question -> question.questionKind() == QuestionKind.MAIN).count()
                + (session.currentQuestion() != null && session.currentQuestion().questionKind() == QuestionKind.MAIN
                ? 1 : 0);
        long publishedQuestions = turns.size() + (session.currentQuestion() == null ? 0 : 1);
        long followUps = publishedQuestions - mainQuestions;
        return new InterviewReview(endSummary(session.endReason()), durationSeconds(auditEvents),
                session.topics().size(), topics.size(), Math.toIntExact(mainQuestions),
                Math.toIntExact(followUps), topics);
    }

    private static InterviewReviewTopic reviewTopic(TopicProgress topic, List<TurnRecord> allTurns,
                                                    com.interviewagent.domain.InterviewQuestion currentQuestion,
                                                    com.interviewagent.domain.InterviewAnswer pendingAnswer) {
        List<TurnRecord> turns = allTurns.stream()
                .filter(turn -> turn.topicId().equals(topic.definition().topicId())).toList();
        List<InterviewReviewQuestion> questions = new java.util.ArrayList<>(turns.stream()
                .map(turn -> new InterviewReviewQuestion(turn.question().questionId(), turn.question().questionText(),
                        turn.question().questionKind(), true, turn.answer().submissionType(), turn.answer().answerText()))
                .toList());
        if (currentQuestion != null && currentQuestion.topicId().equals(topic.definition().topicId())) {
            questions.add(new InterviewReviewQuestion(currentQuestion.questionId(), currentQuestion.questionText(),
                    currentQuestion.questionKind(), false,
                    pendingAnswer == null ? null : pendingAnswer.submissionType(),
                    pendingAnswer == null ? null : pendingAnswer.answerText()));
        }
        if (!topic.closed()) {
            return new InterviewReviewTopic(topic.definition().topicId(), topic.definition().title(),
                    ReviewTopicStatus.INTERRUPTED, null, List.of(), questions);
        }
        LinkedHashSet<String> capabilities = new LinkedHashSet<>();
        turns.forEach(turn -> turn.evaluation().missingPoints().forEach(point -> {
            if (point.capabilityId() != null && !point.capabilityId().isBlank()) {
                capabilities.add(point.capabilityId());
            }
        }));
        return new InterviewReviewTopic(topic.definition().topicId(), topic.definition().title(),
                ReviewTopicStatus.COMPLETED, topic.outcome().result(), List.copyOf(capabilities), questions);
    }

    private static String endSummary(InterviewEndReason reason) {
        return switch (reason) {
            case PLAN_COMPLETED -> "已完成全部面试主题。";
            case QUESTION_LIMIT_REACHED -> "已达到本场面试的问题数量上限。";
            case USER_TERMINATED -> "本场面试由候选人主动结束。";
            case SYSTEM_FAILURE -> "本场面试因系统处理失败而结束，未完成部分不会被判定为结果。";
        };
    }

    private static long durationSeconds(List<AuditEventContract> events) {
        Instant started = events.stream().filter(event -> event.eventType() == AuditEventType.INTERVIEW_STARTED)
                .map(AuditEventContract::occurredAt).min(Comparator.naturalOrder()).orElse(null);
        Instant ended = events.stream().filter(event -> event.eventType() == AuditEventType.INTERVIEW_COMPLETED
                        || event.eventType() == AuditEventType.INTERVIEW_TERMINATED
                        || event.eventType() == AuditEventType.INTERVIEW_FAILED)
                .map(AuditEventContract::occurredAt).max(Comparator.naturalOrder()).orElse(null);
        return started == null || ended == null ? 0 : Math.max(0, Duration.between(started, ended).toSeconds());
    }
}

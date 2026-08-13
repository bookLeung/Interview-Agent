package com.interviewagent.domain;

import java.util.List;

final class InterviewTestData {
    private InterviewTestData() {
    }

    static InterviewPlanDefinition plan() {
        return new InterviewPlanDefinition("plan-001", 1, List.of(
                topic("topic-001", 1, TopicSourceType.INTERNSHIP, Difficulty.INTERMEDIATE),
                topic("topic-002", 2, TopicSourceType.PROJECT, Difficulty.INTERMEDIATE),
                topic("topic-003", 3, TopicSourceType.PROJECT, Difficulty.INTERMEDIATE),
                topic("topic-004", 4, TopicSourceType.EXPERIENCE_RELATED_FOUNDATION, Difficulty.BASIC),
                topic("topic-005", 5, TopicSourceType.INDEPENDENT_FOUNDATION, Difficulty.BASIC)
        ));
    }

    static PlannedTopic topic(String id, int order, TopicSourceType sourceType, Difficulty difficulty) {
        return new PlannedTopic(id, order, sourceType, "主题" + order, "考察目标" + order,
                List.of("java.language"), difficulty);
    }

    static InterviewSession ready(InterviewEngine engine) {
        return engine.createReady("session-001", "profile-001", plan());
    }

    static InterviewQuestion firstQuestion() {
        return new InterviewQuestion("question-001", "请说明第一个主题中的核心设计？",
                QuestionKind.MAIN, QuestionTrigger.INTERVIEW_START, "topic-001", Difficulty.INTERMEDIATE,
                List.of("CAPABILITY:java.language"), List.of("EXPERIENCE:exp-001"));
    }

    static InterviewQuestion nextQuestion(InterviewSession session, FinalActionDecision decision, int sequence) {
        boolean switching = decision.finalAction() == DynamicAction.SWITCH_TOPIC;
        String topicId = switching ? decision.nextTopicId() : session.currentTopic().definition().topicId();
        QuestionKind kind = switching ? QuestionKind.MAIN : QuestionKind.DYNAMIC_FOLLOW_UP;
        QuestionTrigger trigger = switching ? QuestionTrigger.SWITCH_TOPIC
                : QuestionTrigger.valueOf(decision.questionPurpose().name());
        return new InterviewQuestion("question-" + sequence, "请说明第" + sequence + "个测试场景如何处理？",
                kind, trigger, topicId, decision.difficultyAfter(),
                List.of("CAPABILITY:java.language"), List.of("CAPABILITY:java.language"));
    }

    static DecisionContext context(InterviewSession session) {
        TopicProgress next = session.topics().stream().filter(topic -> !topic.started()).findFirst().orElse(null);
        int unstarted = Math.toIntExact(session.topics().stream().filter(topic -> !topic.started()).count());
        return new DecisionContext(session.currentTopic().difficulty(), session.currentTopic().followUpCount(),
                session.totalQuestionCount(), unstarted, session.currentTopic().simplifyUsed(),
                session.currentTopic().consecutiveOffTopicCount(),
                next == null ? null : next.definition().topicId(),
                next == null ? null : next.definition().initialDifficulty());
    }

    static ActionSuggestion suggestion(DynamicAction action) {
        return new ActionSuggestion(action, List.of("CAPABILITY:java.language"), "scripted rationale", null);
    }

    static AnswerEvaluation complete() {
        return evaluation(AnswerStatus.NORMAL, Correctness.CORRECT, Completeness.COMPLETE, AnswerDepth.EXPECTED,
                EvaluationConfidence.HIGH, CoverageAssessment.SUFFICIENT, List.of(), List.of());
    }

    static AnswerEvaluation completeNeedsMoreCoverage() {
        return evaluation(AnswerStatus.NORMAL, Correctness.CORRECT, Completeness.COMPLETE, AnswerDepth.EXPECTED,
                EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT, List.of(), List.of());
    }

    static AnswerEvaluation partial() {
        return evaluation(AnswerStatus.PARTIAL, Correctness.MOSTLY_CORRECT, Completeness.PARTIAL,
                AnswerDepth.SHALLOW, EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT,
                List.of(new EvaluationMissingPoint("missing-001", "缺失点", "java.language")), List.of());
    }

    static AnswerEvaluation incorrect() {
        return evaluation(AnswerStatus.NORMAL, Correctness.INCORRECT, Completeness.INSUFFICIENT,
                AnswerDepth.SHALLOW, EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT,
                List.of(new EvaluationMissingPoint("missing-incorrect", "核心错误", "java.language")), List.of());
    }

    static AnswerEvaluation doNotKnow() {
        return evaluation(AnswerStatus.DO_NOT_KNOW, Correctness.UNKNOWN, Completeness.INSUFFICIENT,
                AnswerDepth.UNKNOWN, EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT,
                List.of(), List.of());
    }

    static AnswerEvaluation offTopic() {
        return evaluation(AnswerStatus.OFF_TOPIC, Correctness.UNKNOWN, Completeness.INSUFFICIENT,
                AnswerDepth.UNKNOWN, EvaluationConfidence.HIGH, CoverageAssessment.INSUFFICIENT,
                List.of(), List.of());
    }

    static AnswerEvaluation lowConfidence() {
        return evaluation(AnswerStatus.PARTIAL, Correctness.UNKNOWN, Completeness.UNKNOWN,
                AnswerDepth.UNKNOWN, EvaluationConfidence.LOW, CoverageAssessment.UNKNOWN,
                List.of(), List.of());
    }

    static AnswerEvaluation ambiguous() {
        return new AnswerEvaluation(
                AnswerStatus.PARTIAL, Relevance.RELEVANT, Correctness.UNKNOWN, Completeness.UNKNOWN,
                AnswerDepth.UNKNOWN, EvaluationConfidence.HIGH, CoverageAssessment.UNKNOWN,
                List.of(), List.of(), List.of(), List.of("clarify-001"),
                AnswerInterpretability.AMBIGUOUS, DifficultyFit.UNKNOWN,
                List.of(new EvaluationClarificationNeed("clarify-001", "evidence-001",
                        "candidate reference is not unique", ClarificationJudgmentImpact.BLOCKS_EVALUATION))
        );
    }

    static AnswerEvaluation evaluation(AnswerStatus status, Correctness correctness, Completeness completeness,
                                       AnswerDepth depth, EvaluationConfidence confidence,
                                       CoverageAssessment coverage, List<EvaluationMissingPoint> missing,
                                       List<String> clarifications) {
        Relevance relevance = status == AnswerStatus.OFF_TOPIC ? Relevance.OFF_TOPIC : Relevance.RELEVANT;
        return new AnswerEvaluation(status, relevance, correctness, completeness, depth, confidence, coverage,
                List.of(), missing, List.of(), clarifications);
    }
}

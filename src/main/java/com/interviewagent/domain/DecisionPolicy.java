package com.interviewagent.domain;

import com.interviewagent.audit.ReasonCode;

import java.util.List;

public final class DecisionPolicy {
    private final LegacyActionMapper legacyActionMapper = new LegacyActionMapper();

    public FinalActionDecision decide(DecisionContext context, AnswerEvaluation evaluation) {
        return decide(context, evaluation, AssessmentMode.FROZEN_PLAN);
    }

    public FinalActionDecision decide(DecisionContext context, AnswerEvaluation evaluation,
                                      AssessmentMode assessmentMode) {
        validate(context, evaluation);

        if (context.totalQuestionCount() >= InterviewLimits.MAX_QUESTIONS_PER_INTERVIEW) {
            return end(context, ReasonCode.INTERVIEW_QUESTION_LIMIT_REACHED,
                    "interview question limit reached");
        }
        if (evaluation.answerStatus() == AnswerStatus.SKIPPED) {
            return switchOrEnd(context, ReasonCode.SKIPPED_BY_CANDIDATE,
                    "candidate skipped current question");
        }
        if (context.followUpCount() >= InterviewLimits.MAX_FOLLOW_UPS_PER_TOPIC) {
            return switchOrEnd(context, ReasonCode.TOPIC_FOLLOW_UP_LIMIT_REACHED,
                    "current topic follow-up limit reached");
        }
        if (!hasDynamicQuestionBudget(context)) {
            return switchOrEnd(context, ReasonCode.QUESTION_BUDGET_RESERVED,
                    "remaining slots are reserved for unstarted topic main questions");
        }
        if (evaluation.answerStatus() == AnswerStatus.DO_NOT_KNOW) {
            if (context.simplifyUsed()) {
                return switchOrEnd(context, ReasonCode.DO_NOT_KNOW_AFTER_SIMPLIFY,
                        "candidate still does not know after one prerequisite check");
            }
            if (context.currentDifficulty() == Difficulty.BASIC) {
                return switchOrEnd(context, ReasonCode.BASIC_DIFFICULTY_FLOOR,
                        "basic difficulty cannot be lowered again");
            }
            return continueCurrent(context, DifficultyDirective.LOWER,
                    QuestionPurpose.CHECK_PREREQUISITE, ReasonCode.PREREQUISITE_CHECK_REQUIRED,
                    List.of(), "candidate does not know at the current difficulty");
        }
        if (evaluation.answerStatus() == AnswerStatus.OFF_TOPIC) {
            if (context.consecutiveOffTopicCount() >= 1) {
                return switchOrEnd(context, ReasonCode.REPEATED_OFF_TOPIC,
                        "candidate is off topic for a consecutive turn");
            }
            if (evaluation.hasBlockingClarificationNeed()) {
                return continueCurrent(context, DifficultyDirective.KEEP,
                        QuestionPurpose.CLARIFY_MEANING, ReasonCode.BLOCKING_AMBIGUITY,
                        blockingClarificationRefs(evaluation),
                        "off-topic answer contains an ambiguity that blocks evaluation");
            }
            return continueCurrent(context, DifficultyDirective.KEEP,
                    QuestionPurpose.REFOCUS_TOPIC, ReasonCode.FIRST_OFF_TOPIC_REFOCUS,
                    List.of(), "first clear off-topic answer is redirected to the current question");
        }
        if (evaluation.hasBlockingClarificationNeed()) {
            return continueCurrent(context, DifficultyDirective.KEEP,
                    QuestionPurpose.CLARIFY_MEANING, ReasonCode.BLOCKING_AMBIGUITY,
                    blockingClarificationRefs(evaluation),
                    "candidate claim cannot be reliably interpreted");
        }
        if (evaluation.confidence() == EvaluationConfidence.LOW) {
            return switchOrEnd(context, ReasonCode.LOW_CONFIDENCE_PROTECTION,
                    "low-confidence evaluation has no concrete blocking ambiguity");
        }
        if (assessmentMode == AssessmentMode.FROZEN_PLAN && canFillRequiredGap(evaluation)) {
            return continueCurrent(context, DifficultyDirective.KEEP,
                    QuestionPurpose.FILL_REQUIRED_GAP, ReasonCode.REQUIRED_POINT_MISSING,
                    missingRequiredPointRefs(evaluation),
                    "clear answer is missing a required point from the current question");
        }
        if (evaluation.difficultyFit() == DifficultyFit.NEEDS_PREREQUISITE_CHECK) {
            if (!context.simplifyUsed() && context.currentDifficulty() != Difficulty.BASIC) {
                return continueCurrent(context, DifficultyDirective.LOWER,
                        QuestionPurpose.CHECK_PREREQUISITE, ReasonCode.PREREQUISITE_CHECK_REQUIRED,
                        List.of(), "current difficulty does not support an effective answer");
            }
            ReasonCode reason = context.simplifyUsed()
                    ? ReasonCode.DO_NOT_KNOW_AFTER_SIMPLIFY
                    : ReasonCode.BASIC_DIFFICULTY_FLOOR;
            return switchOrEnd(context, reason,
                    "prerequisite check is unavailable at the current topic state");
        }
        if (isCompleteAtCurrentQuestion(evaluation)
                && evaluation.coverageAssessment() == CoverageAssessment.INSUFFICIENT) {
            return continueCurrent(context, DifficultyDirective.RAISE,
                    QuestionPurpose.ADD_CONSTRAINT, ReasonCode.ANSWER_COMPLETE_ADD_CONSTRAINT,
                    List.of(), "current question is complete and the topic can add a new constraint");
        }
        if (evaluation.coverageAssessment() == CoverageAssessment.SUFFICIENT) {
            return switchOrEnd(context, ReasonCode.TOPIC_COVERAGE_SUFFICIENT,
                    "current topic coverage is sufficient");
        }
        return switchOrEnd(context, ReasonCode.NO_SAFE_FOLLOW_UP,
                "evaluation does not support a safe current-topic question");
    }

    /**
     * Source-compatibility overload. The legacy model suggestion is deliberately ignored.
     */
    @Deprecated
    public FinalActionDecision decide(DecisionContext context, AnswerEvaluation evaluation,
                                      ActionSuggestion ignoredSuggestion) {
        return decide(context, evaluation);
    }

    private FinalActionDecision continueCurrent(DecisionContext context,
                                                DifficultyDirective difficultyDirective,
                                                QuestionPurpose purpose,
                                                ReasonCode reason,
                                                List<String> focusRefs,
                                                String basis) {
        Difficulty difficultyAfter = switch (difficultyDirective) {
            case KEEP -> context.currentDifficulty();
            case LOWER -> decrease(context.currentDifficulty());
            case RAISE -> increase(context.currentDifficulty());
            default -> throw new DomainRuleViolation("invalid continuing difficulty directive");
        };
        return decision(context, TopicDirective.CONTINUE_CURRENT, difficultyDirective, purpose,
                reason, difficultyAfter, false, false, null, focusRefs, basis);
    }

    private FinalActionDecision switchOrEnd(DecisionContext context, ReasonCode reason, String basis) {
        if (context.lastTopic()) {
            return end(context, reason, basis);
        }
        return decision(context, TopicDirective.SWITCH_TOPIC, DifficultyDirective.FROM_NEXT_TOPIC_PLAN,
                QuestionPurpose.NONE, reason, context.nextTopicInitialDifficulty(), true, false,
                context.nextTopicId(), List.of(), basis);
    }

    private FinalActionDecision end(DecisionContext context, ReasonCode reason, String basis) {
        return decision(context, TopicDirective.END_INTERVIEW, DifficultyDirective.NONE,
                QuestionPurpose.NONE, reason, context.currentDifficulty(), true, true,
                null, List.of(), basis);
    }

    private FinalActionDecision decision(DecisionContext context,
                                         TopicDirective topicDirective,
                                         DifficultyDirective difficultyDirective,
                                         QuestionPurpose purpose,
                                         ReasonCode reason,
                                         Difficulty difficultyAfter,
                                         boolean closeCurrentTopic,
                                         boolean endInterview,
                                         String nextTopicId,
                                         List<String> focusRefs,
                                         String basis) {
        DynamicAction legacyAction = legacyActionMapper.map(topicDirective, difficultyDirective, purpose);
        return new FinalActionDecision(
                legacyAction,
                legacyAction,
                List.of(legacyAction),
                reason,
                context.currentDifficulty(),
                difficultyAfter,
                closeCurrentTopic,
                endInterview,
                nextTopicId,
                focusRefs,
                basis,
                topicDirective,
                difficultyDirective,
                purpose,
                legacyAction,
                LegacyActionSource.SYSTEM_DERIVED_COMPATIBILITY
        );
    }

    private boolean canFillRequiredGap(AnswerEvaluation evaluation) {
        return evaluation.interpretability() != AnswerInterpretability.CONTRADICTORY
                && !evaluation.hasBlockingClarificationNeed()
                && (evaluation.relevance() == Relevance.RELEVANT
                || evaluation.relevance() == Relevance.PARTIALLY_RELEVANT)
                // A clear, relevant answer can omit a required point without asserting it
                // incorrectly. Keep the topic and ask for that bounded gap; only a positive
                // contradiction is ineligible for this path.
                && evaluation.correctness() != Correctness.INCORRECT
                && !evaluation.missingRequiredPoints().isEmpty();
    }

    private boolean isCompleteAtCurrentQuestion(AnswerEvaluation evaluation) {
        return evaluation.interpretability() == AnswerInterpretability.CLEAR
                && (evaluation.correctness() == Correctness.CORRECT
                || evaluation.correctness() == Correctness.MOSTLY_CORRECT)
                && evaluation.completeness() == Completeness.COMPLETE
                && (evaluation.depth() == AnswerDepth.EXPECTED
                || evaluation.depth() == AnswerDepth.DEEP);
    }

    private List<String> blockingClarificationRefs(AnswerEvaluation evaluation) {
        return evaluation.clarificationNeeds().stream()
                .filter(need -> need.judgmentImpact() == ClarificationJudgmentImpact.BLOCKS_EVALUATION)
                .map(need -> "CLARIFICATION_NEED:" + need.clarificationNeedId())
                .toList();
    }

    private List<String> missingRequiredPointRefs(AnswerEvaluation evaluation) {
        return evaluation.missingRequiredPoints().stream()
                .map(point -> "MISSING_POINT:" + point.missingPointId())
                .toList();
    }

    private void validate(DecisionContext context, AnswerEvaluation evaluation) {
        if (context == null || evaluation == null) {
            throw new DomainRuleViolation("decision context and evaluation are required");
        }
        if (evaluation.interpretability() == AnswerInterpretability.CLEAR
                && evaluation.hasBlockingClarificationNeed()) {
            throw new DomainRuleViolation("clear answer cannot contain a blocking clarification need");
        }
        if (evaluation.interpretability() == AnswerInterpretability.AMBIGUOUS
                && evaluation.clarificationNeeds().isEmpty()) {
            throw new DomainRuleViolation("ambiguous answer requires a clarification need");
        }
    }

    private boolean hasDynamicQuestionBudget(DecisionContext context) {
        int remainingSlots = InterviewLimits.MAX_QUESTIONS_PER_INTERVIEW - context.totalQuestionCount();
        return remainingSlots > context.unstartedTopicCount();
    }

    private Difficulty increase(Difficulty current) {
        return switch (current) {
            case BASIC -> Difficulty.INTERMEDIATE;
            case INTERMEDIATE, ADVANCED -> Difficulty.ADVANCED;
        };
    }

    private Difficulty decrease(Difficulty current) {
        return switch (current) {
            case ADVANCED -> Difficulty.INTERMEDIATE;
            case INTERMEDIATE -> Difficulty.BASIC;
            case BASIC -> throw new DomainRuleViolation("basic difficulty cannot be lowered");
        };
    }
}


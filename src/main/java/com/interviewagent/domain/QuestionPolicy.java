package com.interviewagent.domain;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class QuestionPolicy {
    private static final Set<String> FORBIDDEN_PHRASES = Set.of(
            "正确答案", "标准答案", "你答得对", "你答错了", "内部评价", "评分结果"
    );

    public void validateStartQuestion(InterviewSession session, InterviewQuestion question) {
        PlannedTopic first = session.plan().topics().getFirst();
        validateCommon(session, question);
        require(question.questionKind() == QuestionKind.MAIN, "first question must be MAIN");
        require(question.trigger() == QuestionTrigger.INTERVIEW_START, "first question trigger must be INTERVIEW_START");
        require(question.topicId().equals(first.topicId()), "first question must belong to the first topic");
        require(question.difficulty() == first.initialDifficulty(), "first question difficulty must match plan");
    }

    public void validateNextQuestion(InterviewSession session, FinalActionDecision decision,
                                     InterviewQuestion question) {
        validateCommon(session, question);
        if (decision.topicDirective() == TopicDirective.SWITCH_TOPIC) {
            require(!decision.endInterview(), "terminal decision must not publish another question");
            require(question.questionKind() == QuestionKind.MAIN, "switched topic question must be MAIN");
            require(question.trigger() == QuestionTrigger.SWITCH_TOPIC, "switched topic trigger must be SWITCH_TOPIC");
            require(question.topicId().equals(decision.nextTopicId()), "question must belong to decided next topic");
        } else {
            require(decision.topicDirective() == TopicDirective.CONTINUE_CURRENT,
                    "terminal decision must not publish another question");
            require(question.questionKind() == QuestionKind.DYNAMIC_FOLLOW_UP,
                    "continuing decision must publish DYNAMIC_FOLLOW_UP");
            boolean purposeTrigger = question.trigger().name().equals(decision.questionPurpose().name());
            boolean compatibilityTrigger = question.trigger().name().equals(decision.legacyAction().name());
            require(purposeTrigger || compatibilityTrigger,
                    "question trigger must equal the decided purpose or compatibility action");
            require(question.topicId().equals(session.currentTopic().definition().topicId()),
                    "continuing question must stay in current topic");
        }
        require(question.difficulty() == decision.difficultyAfter(),
                "question difficulty must equal final decision difficulty");
    }

    private void validateCommon(InterviewSession session, InterviewQuestion question) {
        require(question != null, "question is required");
        require(question.questionId() != null && !question.questionId().isBlank()
                && question.questionId().length() <= 64, "question id is invalid");
        require(question.questionText() != null && !question.questionText().isBlank()
                && question.questionText().length() <= InterviewLimits.MAX_QUESTION_LENGTH,
                "question text length is invalid");
        require(question.focusRefs() != null && !question.focusRefs().isEmpty(), "question focus refs are required");
        require(question.sourceRefs() != null && !question.sourceRefs().isEmpty(), "question source refs are required");
        long questionMarks = question.questionText().chars().filter(value -> value == '?' || value == '？').count();
        require(questionMarks <= 1, "question must contain at most one question mark");
        String normalized = normalize(question.questionText());
        require(!normalized.isBlank(), "normalized question text is empty");
        FORBIDDEN_PHRASES.forEach(phrase -> require(!question.questionText().contains(phrase),
                "question contains forbidden disclosure phrase: " + phrase));

        Set<String> ids = new HashSet<>();
        Set<String> fingerprints = new HashSet<>();
        session.turns().forEach(turn -> {
            ids.add(turn.question().questionId());
            fingerprints.add(normalize(turn.question().questionText()));
        });
        if (session.currentQuestion() != null) {
            ids.add(session.currentQuestion().questionId());
            fingerprints.add(normalize(session.currentQuestion().questionText()));
        }
        require(!ids.contains(question.questionId()), "question id already exists");
        require(!fingerprints.contains(normalized), "normalized question already exists");
    }

    private String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{S}\\s]+", "");
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new DomainRuleViolation(message);
        }
    }
}

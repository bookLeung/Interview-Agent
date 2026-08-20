package com.interviewagent.userapi;

import com.interviewagent.application.journey.*;
import com.interviewagent.domain.InterviewQuestion;
import com.interviewagent.domain.InterviewSession;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Phase 2 普通用户合同；与可观察内部状态的开发者合同严格分离。 */
public final class InterviewUserApi {
    private InterviewUserApi() {
    }

    public record VersionedCommand(@Positive long expectedSessionVersion) { }

    public record SubmitAnswerRequest(@Positive long expectedSessionVersion,
                                      @NotBlank @Size(max = 64) String questionId,
                                      @NotBlank @Size(max = 64) String answerId,
                                      @NotBlank @Size(max = 4_000) String answerText) { }

    public record SkipQuestionRequest(@Positive long expectedSessionVersion,
                                      @NotBlank @Size(max = 64) String questionId,
                                      @NotBlank @Size(max = 64) String answerId) { }

    public record RetryRequest(@Positive long expectedSessionVersion,
                               @NotBlank @Size(max = 64) String workId) { }

    public record InterviewView(String interviewId, long version, InterviewJourneyPhase phase,
                                int topicIndex, int topicCount, int answeredQuestionCount,
                                CurrentQuestionView currentQuestion, FailureView failure, boolean terminal) {
        static InterviewView from(InterviewJourney journey) {
            InterviewSession session = journey.session();
            InterviewQuestion question = session.currentQuestion();
            int topicIndex = session.topics().isEmpty() ? 0
                    : Math.min(session.currentTopicIndex() + 1, session.topics().size());
            return new InterviewView(session.sessionId(), session.sessionVersion(), journey.phase(), topicIndex,
                    session.topics().size(), session.turns().size(),
                    question == null ? null : new CurrentQuestionView(question.questionId(), question.questionText()),
                    journey.failure() == null ? null : FailureView.from(journey.failure()),
                    journey.terminalResult() != null);
        }
    }

    public record CurrentQuestionView(String questionId, String text) { }

    public record FailureView(String stage, String message, boolean retryable, String workId) {
        static FailureView from(JourneyFailure failure) {
            String message = "PREPARATION".equals(failure.stage())
                    ? "简历处理暂时失败，你可以从当前步骤重试。"
                    : "回答处理暂时失败，本题尚未推进，你可以重试。";
            return new FailureView(failure.stage(), message, failure.retryable(), failure.workId());
        }
    }

    public record ReviewView(String endReason, String summary, long durationSeconds,
                             int plannedTopicCount, int coveredTopicCount,
                             int mainQuestionCount, int followUpQuestionCount,
                             List<TopicReviewView> topics) {
        static ReviewView from(InterviewTerminalResult terminal) {
            InterviewReview review = terminal.review();
            return new ReviewView(terminal.endReason().name(), review.endSummary(), review.durationSeconds(),
                    review.plannedTopicCount(), review.coveredTopicCount(), review.mainQuestionCount(),
                    review.followUpQuestionCount(), review.topics().stream().map(TopicReviewView::from).toList());
        }
    }

    public record TopicReviewView(String title, String status, String result,
                                  List<String> reviewPoints, List<QuestionReviewView> questions) {
        static TopicReviewView from(InterviewReviewTopic topic) {
            List<String> points = topic.reviewCapabilityIds().isEmpty() ? List.of()
                    : List.of("建议复习“" + topic.title() + "”中本场回答尚未覆盖完整的关键知识点。");
            return new TopicReviewView(topic.title(), topic.status().name(),
                    topic.result() == null ? null : topic.result().name(), points,
                    topic.questions().stream().map(QuestionReviewView::from).toList());
        }
    }

    public record QuestionReviewView(String question, String answer, boolean skipped) {
        static QuestionReviewView from(InterviewReviewQuestion value) {
            boolean skipped = value.answerSubmissionType() != null
                    && "SKIPPED".equals(value.answerSubmissionType().name());
            return new QuestionReviewView(value.questionText(), skipped ? null : value.answerText(), skipped);
        }
    }

    static final class NotFoundException extends RuntimeException { }
    static final class ActiveInterviewExistsException extends RuntimeException { }
    static final class ReviewUnavailableException extends RuntimeException { }
}

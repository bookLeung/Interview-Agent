package com.interviewagent.developerapi;

import com.interviewagent.application.journey.*;
import com.interviewagent.domain.InterviewQuestion;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/** 本地开发 API 的显式安全投影；禁止直接返回领域会话对象。 */
public final class InterviewDeveloperApi {
    private InterviewDeveloperApi() {
    }

    public record CreateRequest(@NotBlank @Size(max = 20_000) String resumeText,
                                @Size(max = 20_000) String jdText) {
    }

    public record VersionedCommand(@Positive long expectedSessionVersion) {
    }

    public record SubmitAnswerRequest(@Positive long expectedSessionVersion,
                                      @NotBlank @Size(max = 64) String questionId,
                                      @NotBlank @Size(max = 64) String answerId,
                                      @NotBlank @Size(max = 4_000) String answerText) {
    }

    public record SkipQuestionRequest(@Positive long expectedSessionVersion,
                                      @NotBlank @Size(max = 64) String questionId,
                                      @NotBlank @Size(max = 64) String answerId) {
    }

    public record RetryRequest(@Positive long expectedSessionVersion,
                               @NotBlank @Size(max = 64) String workId) {
    }

    public record InterviewView(String sessionId, long sessionVersion, InterviewJourneyPhase phase,
                                int totalQuestionCount, CurrentQuestionView currentQuestion,
                                FailureView failure, boolean terminal) {
        static InterviewView from(InterviewJourney journey) {
            InterviewQuestion question = journey.session().currentQuestion();
            return new InterviewView(journey.session().sessionId(), journey.session().sessionVersion(), journey.phase(),
                    journey.session().totalQuestionCount(), question == null ? null : CurrentQuestionView.from(question),
                    journey.failure() == null ? null : FailureView.from(journey.failure()), journey.terminalResult() != null);
        }
    }

    public record CurrentQuestionView(String questionId, String questionText, String questionKind, String difficulty) {
        static CurrentQuestionView from(InterviewQuestion question) {
            return new CurrentQuestionView(question.questionId(), question.questionText(),
                    question.questionKind().name(), question.difficulty().name());
        }
    }

    public record FailureView(String stage, String category, boolean retryable, String workId) {
        static FailureView from(JourneyFailure failure) {
            return new FailureView(failure.stage(), failure.category(), failure.retryable(), failure.workId());
        }
    }

    public record TerminalReviewView(String endReason, int totalQuestionCount, ReviewView review) {
        static TerminalReviewView from(InterviewTerminalResult result) {
            return new TerminalReviewView(result.endReason().name(), result.totalQuestionCount(), ReviewView.from(result.review()));
        }
    }

    public record ReviewView(String endSummary, long durationSeconds, int plannedTopicCount, int coveredTopicCount,
                             int mainQuestionCount, int followUpQuestionCount, List<ReviewTopicView> topics) {
        static ReviewView from(InterviewReview review) {
            return new ReviewView(review.endSummary(), review.durationSeconds(), review.plannedTopicCount(),
                    review.coveredTopicCount(), review.mainQuestionCount(), review.followUpQuestionCount(),
                    review.topics().stream().map(ReviewTopicView::from).toList());
        }
    }

    public record ReviewTopicView(String title, String status, String result, List<ReviewQuestionView> questions) {
        static ReviewTopicView from(InterviewReviewTopic topic) {
            return new ReviewTopicView(topic.title(), topic.status().name(),
                    topic.result() == null ? null : topic.result().name(),
                    topic.questions().stream().map(ReviewQuestionView::from).toList());
        }
    }

    /** 不返回候选人的原始作答，避免把可能含隐私的文本重新暴露在开发 API 中。 */
    public record ReviewQuestionView(String questionId, String questionText, String questionKind,
                                     boolean resolved, String submissionType) {
        static ReviewQuestionView from(InterviewReviewQuestion question) {
            return new ReviewQuestionView(question.questionId(), question.questionText(), question.questionKind().name(),
                    question.resolved(), question.answerSubmissionType() == null ? null : question.answerSubmissionType().name());
        }
    }

    static final class NotTerminalException extends RuntimeException {
    }
}

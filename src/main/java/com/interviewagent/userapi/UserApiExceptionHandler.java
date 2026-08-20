package com.interviewagent.userapi;

import com.interviewagent.adapter.input.PdfResumeTextExtractor;
import com.interviewagent.application.IdempotencyConflictException;
import com.interviewagent.application.QuestionGenerationBusyException;
import com.interviewagent.application.SessionVersionConflictException;
import com.interviewagent.domain.DomainRuleViolation;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(assignableTypes = InterviewUserController.class)
public final class UserApiExceptionHandler {
    @ExceptionHandler({MethodArgumentNotValidException.class, MissingRequestHeaderException.class,
            ConstraintViolationException.class, IllegalArgumentException.class, DomainRuleViolation.class,
            PdfResumeTextExtractor.PdfResumeException.class})
    ProblemDetail invalid(Exception exception) {
        String message = exception instanceof PdfResumeTextExtractor.PdfResumeException
                || exception instanceof IllegalArgumentException ? exception.getMessage() : "请检查输入后重试。";
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", message);
    }

    @ExceptionHandler({InterviewUserApi.ActiveInterviewExistsException.class, DataIntegrityViolationException.class})
    ProblemDetail activeExists(Exception ignored) {
        return problem(HttpStatus.CONFLICT, "ACTIVE_INTERVIEW_EXISTS", "你已有一场未结束的面试，请先继续或删除该场次。");
    }

    @ExceptionHandler({SessionVersionConflictException.class, IdempotencyConflictException.class})
    ProblemDetail conflict(Exception ignored) {
        return problem(HttpStatus.CONFLICT, "STATE_CHANGED", "面试状态已经更新，请刷新后继续。");
    }

    @ExceptionHandler(QuestionGenerationBusyException.class)
    ProblemDetail busy(Exception ignored) {
        ProblemDetail detail = problem(HttpStatus.CONFLICT, "PROCESSING", "本题仍在处理中，请稍后刷新。");
        detail.setProperty("retryable", true);
        return detail;
    }

    @ExceptionHandler(InterviewUserApi.NotFoundException.class)
    ProblemDetail missing(Exception ignored) {
        return problem(HttpStatus.NOT_FOUND, "INTERVIEW_NOT_FOUND", "没有找到这场面试，数据可能已被删除。");
    }

    @ExceptionHandler(InterviewUserApi.ReviewUnavailableException.class)
    ProblemDetail reviewUnavailable(Exception ignored) {
        return problem(HttpStatus.CONFLICT, "REVIEW_UNAVAILABLE", "面试结束后才能查看复盘。");
    }

    private ProblemDetail problem(HttpStatus status, String code, String message) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setTitle(code);
        return detail;
    }
}

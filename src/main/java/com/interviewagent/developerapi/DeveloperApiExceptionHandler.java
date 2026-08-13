package com.interviewagent.developerapi;

import com.interviewagent.application.IdempotencyConflictException;
import com.interviewagent.application.QuestionGenerationBusyException;
import com.interviewagent.application.SessionVersionConflictException;
import com.interviewagent.domain.DomainRuleViolation;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;

/** 仅返回稳定错误分类，避免将内部状态、原始输入或模型信息泄露给调用方。 */
@RestControllerAdvice(assignableTypes = InterviewDeveloperController.class)
public final class DeveloperApiExceptionHandler {
    @ExceptionHandler({MethodArgumentNotValidException.class, MissingRequestHeaderException.class,
            IllegalArgumentException.class, DomainRuleViolation.class})
    ProblemDetail invalidRequest(Exception ignored) {
        return problem(HttpStatus.BAD_REQUEST, "INVALID_REQUEST");
    }

    @ExceptionHandler({SessionVersionConflictException.class, IdempotencyConflictException.class})
    ProblemDetail conflict(Exception ignored) {
        return problem(HttpStatus.CONFLICT, "COMMAND_CONFLICT");
    }

    @ExceptionHandler(QuestionGenerationBusyException.class)
    ProblemDetail busy(QuestionGenerationBusyException ignored) {
        ProblemDetail detail = problem(HttpStatus.CONFLICT, "PROCESSING_BUSY");
        detail.setProperty("retryable", true);
        return detail;
    }

    @ExceptionHandler(InterviewDeveloperApi.NotTerminalException.class)
    ProblemDetail notTerminal(InterviewDeveloperApi.NotTerminalException ignored) {
        return problem(HttpStatus.CONFLICT, "TERMINAL_REVIEW_UNAVAILABLE");
    }

    private static ProblemDetail problem(HttpStatus status, String code) {
        ProblemDetail detail = ProblemDetail.forStatusAndDetail(status, code);
        detail.setTitle(code);
        return detail;
    }
}

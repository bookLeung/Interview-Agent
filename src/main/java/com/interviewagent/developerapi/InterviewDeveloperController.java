package com.interviewagent.developerapi;

import com.interviewagent.application.journey.InterviewJourney;
import com.interviewagent.application.journey.InterviewJourneyCommands;
import com.interviewagent.application.journey.InterviewJourneyService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import java.nio.charset.StandardCharsets;

/**
 * 仅供本地开发调用的 I6 HTTP 门面。
 *
 * <p>此控制器只将 HTTP 请求翻译为既有的 Journey 命令，绝不直接写库，
 * 因而不会绕过 QuestionBundle 冻结、租约、幂等、审计或恢复校验。</p>
 */
@RestController
@RequestMapping("/api/developer/interviews")
public final class InterviewDeveloperController {
    private final InterviewJourneyService journeyService;

    public InterviewDeveloperController(InterviewJourneyService journeyService) {
        this.journeyService = journeyService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public InterviewDeveloperApi.InterviewView create(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody InterviewDeveloperApi.CreateRequest request) {
        // 创建命令也必须具备可重放性：同一幂等键稳定映射到同一场次，
        // 再由 I6 的指纹校验拒绝同键不同请求体。
        String sessionId = "local-" + UUID.nameUUIDFromBytes(idempotencyKey.getBytes(StandardCharsets.UTF_8));
        return InterviewDeveloperApi.InterviewView.from(journeyService.create(new InterviewJourneyCommands.Create(
                sessionId, request.resumeText(), request.jdText(), idempotencyKey)));
    }

    @GetMapping("/{sessionId}")
    public InterviewDeveloperApi.InterviewView current(@PathVariable @NotBlank String sessionId) {
        return InterviewDeveloperApi.InterviewView.from(journeyService.current(sessionId));
    }

    @PostMapping("/{sessionId}/start")
    public InterviewDeveloperApi.InterviewView start(
            @PathVariable @NotBlank String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody InterviewDeveloperApi.VersionedCommand request) {
        return InterviewDeveloperApi.InterviewView.from(journeyService.start(new InterviewJourneyCommands.Start(
                sessionId, request.expectedSessionVersion(), idempotencyKey)));
    }

    @PostMapping("/{sessionId}/answers")
    public InterviewDeveloperApi.InterviewView submitAnswer(
            @PathVariable @NotBlank String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody InterviewDeveloperApi.SubmitAnswerRequest request) {
        return InterviewDeveloperApi.InterviewView.from(journeyService.submitAnswer(
                new InterviewJourneyCommands.SubmitAnswer(sessionId, request.expectedSessionVersion(),
                        request.questionId(), request.answerId(), request.answerText(), idempotencyKey)));
    }

    @PostMapping("/{sessionId}/skips")
    public InterviewDeveloperApi.InterviewView skipQuestion(
            @PathVariable @NotBlank String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody InterviewDeveloperApi.SkipQuestionRequest request) {
        return InterviewDeveloperApi.InterviewView.from(journeyService.skipQuestion(
                new InterviewJourneyCommands.SkipQuestion(sessionId, request.expectedSessionVersion(),
                        request.questionId(), request.answerId(), idempotencyKey)));
    }

    @PostMapping("/{sessionId}/retries/preparation")
    public InterviewDeveloperApi.InterviewView retryPreparation(
            @PathVariable @NotBlank String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody InterviewDeveloperApi.RetryRequest request) {
        return InterviewDeveloperApi.InterviewView.from(journeyService.retryPreparation(
                new InterviewJourneyCommands.RetryPreparation(sessionId, request.expectedSessionVersion(),
                        request.workId(), idempotencyKey)));
    }

    @PostMapping("/{sessionId}/retries/turn")
    public InterviewDeveloperApi.InterviewView retryTurn(
            @PathVariable @NotBlank String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody InterviewDeveloperApi.RetryRequest request) {
        return InterviewDeveloperApi.InterviewView.from(journeyService.retryTurn(
                new InterviewJourneyCommands.RetryTurn(sessionId, request.expectedSessionVersion(),
                        request.workId(), idempotencyKey)));
    }

    @PostMapping("/{sessionId}/terminate")
    public InterviewDeveloperApi.InterviewView terminate(
            @PathVariable @NotBlank String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @Valid @RequestBody InterviewDeveloperApi.VersionedCommand request) {
        return InterviewDeveloperApi.InterviewView.from(journeyService.terminate(new InterviewJourneyCommands.Terminate(
                sessionId, request.expectedSessionVersion(), idempotencyKey)));
    }

    @GetMapping("/{sessionId}/terminal-review")
    public InterviewDeveloperApi.TerminalReviewView terminalReview(@PathVariable @NotBlank String sessionId) {
        InterviewJourney journey = journeyService.current(sessionId);
        if (journey.terminalResult() == null) {
            throw new InterviewDeveloperApi.NotTerminalException();
        }
        return InterviewDeveloperApi.TerminalReviewView.from(journey.terminalResult());
    }
}

package com.interviewagent.userapi;

import com.interviewagent.adapter.input.PdfResumeTextExtractor;
import com.interviewagent.application.journey.InterviewJourney;
import com.interviewagent.application.journey.InterviewJourneyCommands;
import com.interviewagent.application.journey.InterviewJourneyService;
import com.interviewagent.application.TurnProcessingException;
import com.interviewagent.application.preparation.PreparationProcessingException;
import com.interviewagent.persistence.JdbcInterviewStore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

/** 固定测试用户的 Phase 2 HTTP 门面；所有状态推进继续经过 Journey 服务。 */
@RestController
@RequestMapping("/api/interviews")
public final class InterviewUserController {
    private static final String CANDIDATE_ID = JdbcInterviewStore.FIXED_CANDIDATE_ID;
    private final InterviewJourneyService journeys;
    private final JdbcInterviewStore store;
    private final PdfResumeTextExtractor pdfExtractor = new PdfResumeTextExtractor();

    public InterviewUserController(InterviewJourneyService journeys, JdbcInterviewStore store) {
        this.journeys = journeys;
        this.store = store;
    }

    @GetMapping("/active")
    public ResponseEntity<InterviewUserApi.InterviewView> active() {
        Optional<String> sessionId = store.findActiveSessionId(CANDIDATE_ID);
        return sessionId.map(id -> ResponseEntity.ok(view(journeys.current(id))))
                .orElseGet(() -> ResponseEntity.noContent().build());
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public synchronized InterviewUserApi.InterviewView create(
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String idempotencyKey,
            @RequestPart(name = "resumeFile", required = false) MultipartFile resumeFile,
            @RequestParam(name = "resumeText", required = false) @Size(max = 20_000) String resumeText,
            @RequestParam(name = "jdText", required = false) @Size(max = 20_000) String jdText) {
        String sessionId = "interview-" + UUID.nameUUIDFromBytes(
                (CANDIDATE_ID + ':' + idempotencyKey).getBytes(StandardCharsets.UTF_8));
        Optional<String> active = store.findActiveSessionId(CANDIDATE_ID);
        if (active.isPresent() && !active.get().equals(sessionId)) {
            throw new InterviewUserApi.ActiveInterviewExistsException();
        }
        String resolvedResume = resolveResume(resumeFile, resumeText);
        try {
            return view(journeys.create(new InterviewJourneyCommands.Create(
                    sessionId, resolvedResume, blankToNull(jdText), idempotencyKey)));
        } catch (PreparationProcessingException failure) {
            // 准备服务已持久化失败检查点；用户拿到可操作状态，而不是内部异常。
            return view(journeys.current(sessionId));
        }
    }

    @GetMapping("/{sessionId}")
    public InterviewUserApi.InterviewView current(@PathVariable String sessionId) {
        requireOwnership(sessionId);
        return view(journeys.current(sessionId));
    }

    @PostMapping("/{sessionId}/start")
    public InterviewUserApi.InterviewView start(@PathVariable String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @Valid @RequestBody InterviewUserApi.VersionedCommand request) {
        requireOwnership(sessionId);
        return view(journeys.start(new InterviewJourneyCommands.Start(sessionId,
                request.expectedSessionVersion(), key)));
    }

    @PostMapping("/{sessionId}/answers")
    public InterviewUserApi.InterviewView answer(@PathVariable String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @Valid @RequestBody InterviewUserApi.SubmitAnswerRequest request) {
        requireOwnership(sessionId);
        try {
            return view(journeys.submitAnswer(new InterviewJourneyCommands.SubmitAnswer(sessionId,
                    request.expectedSessionVersion(), request.questionId(), request.answerId(),
                    request.answerText(), key)));
        } catch (TurnProcessingException failure) {
            return view(journeys.current(sessionId));
        }
    }

    @PostMapping("/{sessionId}/skips")
    public InterviewUserApi.InterviewView skip(@PathVariable String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @Valid @RequestBody InterviewUserApi.SkipQuestionRequest request) {
        requireOwnership(sessionId);
        try {
            return view(journeys.skipQuestion(new InterviewJourneyCommands.SkipQuestion(sessionId,
                    request.expectedSessionVersion(), request.questionId(), request.answerId(), key)));
        } catch (TurnProcessingException failure) {
            return view(journeys.current(sessionId));
        }
    }

    @PostMapping("/{sessionId}/retries/preparation")
    public InterviewUserApi.InterviewView retryPreparation(@PathVariable String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @Valid @RequestBody InterviewUserApi.RetryRequest request) {
        requireOwnership(sessionId);
        try {
            return view(journeys.retryPreparation(new InterviewJourneyCommands.RetryPreparation(sessionId,
                    request.expectedSessionVersion(), request.workId(), key)));
        } catch (PreparationProcessingException failure) {
            return view(journeys.current(sessionId));
        }
    }

    @PostMapping("/{sessionId}/retries/turn")
    public InterviewUserApi.InterviewView retryTurn(@PathVariable String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @Valid @RequestBody InterviewUserApi.RetryRequest request) {
        requireOwnership(sessionId);
        try {
            return view(journeys.retryTurn(new InterviewJourneyCommands.RetryTurn(sessionId,
                    request.expectedSessionVersion(), request.workId(), key)));
        } catch (TurnProcessingException failure) {
            return view(journeys.current(sessionId));
        }
    }

    @PostMapping("/{sessionId}/terminate")
    public InterviewUserApi.InterviewView terminate(@PathVariable String sessionId,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 64) String key,
            @Valid @RequestBody InterviewUserApi.VersionedCommand request) {
        requireOwnership(sessionId);
        return view(journeys.terminate(new InterviewJourneyCommands.Terminate(sessionId,
                request.expectedSessionVersion(), key)));
    }

    @GetMapping("/{sessionId}/review")
    public InterviewUserApi.ReviewView review(@PathVariable String sessionId) {
        requireOwnership(sessionId);
        InterviewJourney journey = journeys.current(sessionId);
        if (journey.terminalResult() == null) {
            throw new InterviewUserApi.ReviewUnavailableException();
        }
        return InterviewUserApi.ReviewView.from(journey.terminalResult());
    }

    @DeleteMapping("/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable String sessionId) {
        if (!store.deleteInterview(CANDIDATE_ID, sessionId)) {
            throw new InterviewUserApi.NotFoundException();
        }
    }

    private InterviewUserApi.InterviewView view(InterviewJourney journey) {
        return InterviewUserApi.InterviewView.from(journey);
    }

    private void requireOwnership(String sessionId) {
        if (!store.candidateOwnsSession(CANDIDATE_ID, sessionId)) {
            throw new InterviewUserApi.NotFoundException();
        }
    }

    private String resolveResume(MultipartFile file, String text) {
        boolean hasFile = file != null && !file.isEmpty();
        boolean hasText = text != null && !text.isBlank();
        if (hasFile == hasText) {
            throw new IllegalArgumentException("请上传一份 PDF 或粘贴简历文本，两者选择其一");
        }
        if (hasText) {
            return text.strip();
        }
        String contentType = file.getContentType();
        if (contentType != null && !MediaType.APPLICATION_PDF_VALUE.equalsIgnoreCase(contentType)) {
            throw new IllegalArgumentException("只支持 PDF 文件");
        }
        byte[] bytes = null;
        try {
            bytes = file.getBytes();
            return pdfExtractor.extract(bytes);
        } catch (IOException exception) {
            throw new PdfResumeTextExtractor.PdfResumeException("PDF 上传读取失败，请重试或粘贴简历文本", exception);
        } finally {
            if (bytes != null) {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}

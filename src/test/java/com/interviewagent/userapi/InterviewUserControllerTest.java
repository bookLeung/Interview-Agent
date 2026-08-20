package com.interviewagent.userapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "interview.datasource.url=jdbc:h2:mem:user-api-test;DB_CLOSE_DELAY=-1;MODE=PostgreSQL")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class InterviewUserControllerTest {
    @Autowired MockMvc mvc;
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void textJourneyRestoresPreventsSecondActiveSessionReviewsAndDeletes() throws Exception {
        JsonNode created = json(mvc.perform(multipart("/api/interviews")
                        .header("Idempotency-Key", "user-create-text-001")
                        .param("resumeText", "Java 后端项目，使用 Redis 和 Spring")
                        .param("jdText", "Java 后端实习生"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.phase").value("READY_TO_START"))
                .andExpect(jsonPath("$.topicCount").value(5))
                .andExpect(jsonPath("$.currentQuestion").doesNotExist())
                .andReturn().getResponse().getContentAsString());
        String interviewId = created.path("interviewId").asText();

        mvc.perform(multipart("/api/interviews")
                        .header("Idempotency-Key", "user-create-text-001")
                        .param("resumeText", "Java 后端项目，使用 Redis 和 Spring")
                        .param("jdText", "Java 后端实习生"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.interviewId").value(interviewId))
                .andExpect(jsonPath("$.version").value(created.path("version").asLong()));

        mvc.perform(get("/api/interviews/active"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.interviewId").value(interviewId));
        mvc.perform(multipart("/api/interviews").header("Idempotency-Key", "second-create")
                        .param("resumeText", "另一份 Java 简历"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("ACTIVE_INTERVIEW_EXISTS"));

        JsonNode started = command(interviewId, "/start", created.path("version").asLong(), "start-001", null);
        assertThat(started.path("phase").asText()).isEqualTo("AWAITING_ANSWER");
        assertThat(started.path("currentQuestion").path("text").asText()).isNotBlank();

        long version = started.path("version").asLong();
        String questionId = started.path("currentQuestion").path("questionId").asText();
        String answerBody = mapper.createObjectNode().put("expectedSessionVersion", version)
                .put("questionId", questionId).put("answerId", "answer-user-001")
                .put("answerText", "我会先说明 Redis 的数据结构选择，再处理一致性与异常恢复。").toString();
        String first = mvc.perform(post("/api/interviews/{id}/answers", interviewId)
                        .header("Idempotency-Key", "answer-key-001")
                        .contentType("application/json").content(answerBody))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String replay = mvc.perform(post("/api/interviews/{id}/answers", interviewId)
                        .header("Idempotency-Key", "answer-key-001")
                        .contentType("application/json").content(answerBody))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(replay).path("version").asLong())
                .isEqualTo(mapper.readTree(first).path("version").asLong());

        JsonNode afterAnswer = mapper.readTree(first);
        JsonNode terminated = command(interviewId, "/terminate", afterAnswer.path("version").asLong(),
                "terminate-001", null);
        assertThat(terminated.path("terminal").asBoolean()).isTrue();

        mvc.perform(get("/api/interviews/{id}/review", interviewId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endReason").value("USER_TERMINATED"))
                .andExpect(jsonPath("$.topics[0].questions[0].answer").value(
                        "我会先说明 Redis 的数据结构选择，再处理一致性与异常恢复。"))
                .andExpect(jsonPath("$.score").doesNotExist());

        mvc.perform(delete("/api/interviews/{id}", interviewId)).andExpect(status().isNoContent());
        mvc.perform(get("/api/interviews/{id}", interviewId)).andExpect(status().isNotFound());
    }

    @Test
    void acceptsTextPdfAndRejectsImageOnlyPdf() throws Exception {
        byte[] textPdf = pdf(true);
        JsonNode created = json(mvc.perform(multipart("/api/interviews")
                        .file(new MockMultipartFile("resumeFile", "resume.pdf", "application/pdf", textPdf))
                        .header("Idempotency-Key", "pdf-create-001"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        mvc.perform(delete("/api/interviews/{id}", created.path("interviewId").asText()))
                .andExpect(status().isNoContent());

        mvc.perform(multipart("/api/interviews")
                        .file(new MockMultipartFile("resumeFile", "scan.pdf", "application/pdf", pdf(false)))
                        .header("Idempotency-Key", "pdf-create-002"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("文字型 PDF")));
    }

    private JsonNode command(String id, String suffix, long version, String key, String extra) throws Exception {
        String body = extra == null ? "{\"expectedSessionVersion\":" + version + "}" : extra;
        return json(mvc.perform(post("/api/interviews/{id}" + suffix, id)
                        .header("Idempotency-Key", key).contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode json(String value) throws Exception { return mapper.readTree(value); }

    private byte[] pdf(boolean withText) throws Exception {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            if (withText) {
                try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                    stream.beginText();
                    stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    stream.newLineAtOffset(72, 720);
                    stream.showText("Java backend project with Redis and Spring");
                    stream.endText();
                }
            }
            document.save(output);
            return output.toByteArray();
        }
    }
}

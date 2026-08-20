package com.interviewagent.developerapi;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "interview.datasource.url=jdbc:h2:mem:developer-api-test;DB_CLOSE_DELAY=-1;MODE=PostgreSQL")
@AutoConfigureMockMvc
class InterviewDeveloperControllerTest {
    @Autowired
    private MockMvc mvc;

    @Test
    void createStartsARealOfflineJourneyAndOnlyReturnsSafeState() throws Exception {

        mvc.perform(post("/api/developer/interviews")
                        .header("Idempotency-Key", "create-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeText\":\"Java candidate experience\",\"jdText\":\"Java backend\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sessionId").value(org.hamcrest.Matchers.startsWith("local-")))
                .andExpect(jsonPath("$.phase").value("READY_TO_START"))
                .andExpect(jsonPath("$.currentQuestion").doesNotExist())
                .andExpect(jsonPath("$.candidateProfile").doesNotExist())
                .andExpect(jsonPath("$.plan").doesNotExist());

        mvc.perform(post("/api/developer/interviews")
                        .header("Idempotency-Key", "create-001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resumeText\":\"Java candidate experience\",\"jdText\":\"Java backend\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sessionVersion").value(2))
                .andExpect(jsonPath("$.phase").value("READY_TO_START"));
    }

    @Test
    void rejectsMissingIdempotencyKeyWithStableError() throws Exception {
        mvc.perform(post("/api/developer/interviews/session-001/start")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"expectedSessionVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("INVALID_REQUEST"));
    }
}

package com.nexaops.backend.rag;

import java.util.List;

import com.nexaops.backend.admin.AdminAuthService;
import com.nexaops.backend.security.EntraSecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = RagAnswerController.class, properties = {
        "nexaops.admin.username=test-admin", "nexaops.admin.password=test-secret"
})
@Import({EntraSecurityConfiguration.class, AdminAuthService.class})
class RagAnswerControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AdminAuthService authService;

    @MockitoBean
    private RagAnswerService ragAnswerService;

    @Test
    void returnsAnswerCitationsAndRetrievedSources() throws Exception {
        RagCitation citation = new RagCitation("S1", "doc-1", "policy.pdf", "9", 2, 4,
                "Approval", "Page 4", 0.88);
        RagSource source = new RagSource("S1", "doc-1", "policy.pdf", "9", 2, 4,
                "Approval", "Page 4", 0.88, "Administrator approval is required.");
        when(ragAnswerService.answer(new RagAnswerRequest("Who approves access?", 5)))
                .thenReturn(new RagAnswerResponse("Who approves access?", "A system administrator [S1].",
                        true, List.of(citation), List.of(source)));

        String token = authService.login("test-admin", "test-secret").token();
        mockMvc.perform(post("/api/rag/answer").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"Who approves access?\",\"top_k\":5}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.hasContext").value(true))
                .andExpect(jsonPath("$.answer").value("A system administrator [S1]."))
                .andExpect(jsonPath("$.citations[0].filename").value("policy.pdf"))
                .andExpect(jsonPath("$.citations[0].pageNumber").value(4))
                .andExpect(jsonPath("$.sources[0].text").value("Administrator approval is required."));
    }

    @Test
    void returnsSafeStructuredErrorsForPythonFailures() throws Exception {
        when(ragAnswerService.answer(new RagAnswerRequest("query", 5)))
                .thenThrow(new RagException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                        "The answer service is unavailable or timed out."));

        String token = authService.login("test-admin", "test-secret").token();
        mockMvc.perform(post("/api/rag/answer").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"query\",\"top_k\":5}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value("The answer service is unavailable or timed out."));
    }

    @Test
    void rejectsMalformedRequestFieldTypesWithSafeBadRequest() throws Exception {
        String token = authService.login("test-admin", "test-secret").token();
        mockMvc.perform(post("/api/rag/answer").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"query\",\"top_k\":\"many\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The request body or its field types are invalid."));
    }
}

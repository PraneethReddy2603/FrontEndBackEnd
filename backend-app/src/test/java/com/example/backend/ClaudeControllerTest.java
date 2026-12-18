package com.example.backend;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.backend.controller.ClaudeController;
import com.example.backend.service.ClaudeApiService;
import com.example.backend.service.ClaudeApiService.ToolCallResult;
import com.example.backend.service.ClaudeApiService.ToolExecutionTrace;
import com.example.backend.service.CostTrackerService;
import com.example.backend.service.CostTrackerService.ApiCallCostRecord;
import com.example.backend.service.CostTrackerService.RequestCostSummary;
import com.example.backend.service.CostTrackerService.SessionCostSnapshot;
import java.math.BigDecimal;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ClaudeController.class)
class ClaudeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ClaudeApiService claudeApiService;

    @MockBean
    private CostTrackerService costTrackerService;

    @Test
    void healthEndpointReturnsOk() throws Exception {
        given(claudeApiService.getModel()).willReturn("claude-sonnet-5-5");

        mockMvc.perform(get("/api/claude/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.model").value("claude-sonnet-5-5"));
    }

    @Test
    void askEndpointReturnsClaudeTextAndCost() throws Exception {
        RequestCostSummary cost = sampleCostSummary("/api/claude/ask", "claude-sonnet-5-5");
        given(claudeApiService.invokeClaudeBasic(anyString()))
                .willReturn(new ToolCallResult(
                        "Systems nominal. Ready for launch.",
                        "claude-sonnet-5-5",
                        Collections.emptyList(),
                        cost));

        mockMvc.perform(post("/api/claude/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"What is an AI agent?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("Systems nominal. Ready for launch."))
                .andExpect(jsonPath("$.model").value("claude-sonnet-5-5"))
                .andExpect(jsonPath("$.cost.requestId").value("req12345"))
                .andExpect(jsonPath("$.cost.totalTokens").value(150));
    }

    @Test
    void askEndpointReturnsBadRequestWhenApiKeyMissing() throws Exception {
        given(claudeApiService.invokeClaudeBasic(anyString()))
                .willThrow(new IllegalStateException("Anthropic API key is missing."));

        mockMvc.perform(post("/api/claude/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"Test\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Anthropic API key is missing."));
    }

    @Test
    void askWithToolsEndpointReturnsTextToolTracesAndCost() throws Exception {
        RequestCostSummary cost = sampleCostSummary("/api/claude/tools/ask", "gemini-3.5-flash-lite");
        ToolCallResult toolResult = new ToolCallResult(
                "All tests passed.",
                "gemini-3.5-flash-lite",
                Collections.singletonList(new ToolExecutionTrace("run_tests", "Exit code: 0", false)),
                cost);
        given(claudeApiService.invokeClaudeWithTools(anyString())).willReturn(toolResult);

        mockMvc.perform(post("/api/claude/tools/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"Run tests\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("All tests passed."))
                .andExpect(jsonPath("$.model").value("gemini-3.5-flash-lite"))
                .andExpect(jsonPath("$.toolCalls[0].toolName").value("run_tests"))
                .andExpect(jsonPath("$.toolCalls[0].output").value("Exit code: 0"))
                .andExpect(jsonPath("$.cost.apiCalls[0].model").value("gemini-3.5-flash-lite"));
    }

    @Test
    void costsEndpointReturnsSessionSnapshot() throws Exception {
        RequestCostSummary summary = sampleCostSummary("/api/claude/ask", "gemini-3.5-flash-lite");
        SessionCostSnapshot snapshot = new SessionCostSnapshot(
                1L,
                1L,
                100L,
                50L,
                150L,
                new BigDecimal("0.00003000"),
                Collections.singletonList(summary));
        given(costTrackerService.getSessionSnapshot()).willReturn(snapshot);

        mockMvc.perform(get("/api/claude/costs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRequests").value(1))
                .andExpect(jsonPath("$.totalApiCalls").value(1))
                .andExpect(jsonPath("$.totalTokens").value(150))
                .andExpect(jsonPath("$.recentRequests[0].requestId").value("req12345"));
    }

    private RequestCostSummary sampleCostSummary(String endpoint, String model) {
        ApiCallCostRecord call = new ApiCallCostRecord(
                "gemini",
                model,
                1,
                100L,
                50L,
                150L,
                new BigDecimal("0.00001000"),
                new BigDecimal("0.00002000"),
                new BigDecimal("0.00003000"));
        return new RequestCostSummary(
                "req12345",
                endpoint,
                100L,
                50L,
                150L,
                new BigDecimal("0.00003000"),
                Collections.singletonList(call));
    }
}

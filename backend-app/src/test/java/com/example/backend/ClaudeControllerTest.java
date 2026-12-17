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

    @Test
    void healthEndpointReturnsOk() throws Exception {
        given(claudeApiService.getModel()).willReturn("claude-sonnet-5-5");

        mockMvc.perform(get("/api/claude/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"))
                .andExpect(jsonPath("$.model").value("claude-sonnet-5-5"));
    }

    @Test
    void askEndpointReturnsClaudeText() throws Exception {
        given(claudeApiService.invokeClaudeBasic(anyString()))
                .willReturn(new ToolCallResult(
                        "Systems nominal. Ready for launch.",
                        "claude-sonnet-5-5",
                        Collections.emptyList()));

        mockMvc.perform(post("/api/claude/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"What is an AI agent?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("Systems nominal. Ready for launch."))
                .andExpect(jsonPath("$.model").value("claude-sonnet-5-5"));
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
    void askWithToolsEndpointReturnsTextAndToolTraces() throws Exception {
        ToolCallResult toolResult = new ToolCallResult(
                "All tests passed.",
                "claude-sonnet-5-5",
                Collections.singletonList(new ToolExecutionTrace("run_tests", "Exit code: 0", false)));
        given(claudeApiService.invokeClaudeWithTools(anyString())).willReturn(toolResult);

        mockMvc.perform(post("/api/claude/tools/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"prompt\":\"Run tests\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("All tests passed."))
                .andExpect(jsonPath("$.model").value("claude-sonnet-5-5"))
                .andExpect(jsonPath("$.toolCalls[0].toolName").value("run_tests"))
                .andExpect(jsonPath("$.toolCalls[0].output").value("Exit code: 0"));
    }
}


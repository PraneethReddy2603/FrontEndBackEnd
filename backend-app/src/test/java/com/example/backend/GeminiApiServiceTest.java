package com.example.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.backend.service.ClaudeApiService;
import com.example.backend.service.ClaudeApiService.ToolCallResult;
import com.example.backend.service.GeminiApiService;
import com.example.backend.service.ToolExecutorService;
import com.example.backend.tools.AgentTool;
import com.example.backend.tools.FileReadTool;
import com.example.backend.tools.FileWriteTool;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GeminiApiServiceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    Path tempWorkspace;

    @Test
    void invokeGeminiThrowsWhenApiKeyMissing() {
        GeminiApiService service = new GeminiApiService("", "gemini-3.5-flash-lite", Collections.<AgentTool>emptyList());
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.invokeGemini("What is an AI agent?")
        );
        assertTrue(ex.getMessage().contains("application.yml"));
    }

    @Test
    void invokeGeminiWithToolsExecutesWriteAndReadLoop() {
        List<AgentTool> tools = Arrays.<AgentTool>asList(
                new FileWriteTool(tempWorkspace.toString()),
                new FileReadTool(tempWorkspace.toString())
        );

        final AtomicInteger callCount = new AtomicInteger(0);
        GeminiApiService service = new GeminiApiService("AIza-test-placeholder", "gemini-3.5-flash-lite", tools) {
            @Override
            protected JsonNode sendGenerateContentRequest(ObjectNode requestBody) {
                int step = callCount.incrementAndGet();
                if (step == 1) {
                    ObjectNode args = MAPPER.createObjectNode();
                    args.put("path", "gemini-note.txt");
                    args.put("content", "Hello from Gemini tool!");
                    return functionCallResponse(FileWriteTool.TOOL_NAME, args);
                }
                if (step == 2) {
                    assertEquals("user", requestBody.path("contents").get(2).path("role").asText());
                    ObjectNode args = MAPPER.createObjectNode();
                    args.put("path", "gemini-note.txt");
                    return functionCallResponse(FileReadTool.TOOL_NAME, args);
                }
                return textResponse("Gemini verified: Hello from Gemini tool!");
            }
        };

        ToolCallResult result = service.invokeGeminiWithTools("Write and read gemini-note.txt");

        assertEquals("Gemini verified: Hello from Gemini tool!", result.getText());
        assertEquals("gemini-3.5-flash-lite", result.getModel());
        assertEquals(2, result.getToolCalls().size());
        assertEquals(FileWriteTool.TOOL_NAME, result.getToolCalls().get(0).getToolName());
        assertFalse(result.getToolCalls().get(0).isError());
        assertEquals(FileReadTool.TOOL_NAME, result.getToolCalls().get(1).getToolName());
        assertEquals("Hello from Gemini tool!", result.getToolCalls().get(1).getOutput());
        assertEquals(3, result.getCost().getApiCalls().size());
        assertEquals(45L, result.getCost().getTotalInputTokens());
        assertEquals(18L, result.getCost().getTotalOutputTokens());
    }

    @Test
    void claudeServiceFallsBackToGeminiWhenAnthropicFails() {
        GeminiApiService geminiFallback = new GeminiApiService(
                "AIza-test-placeholder",
                "gemini-3.5-flash-lite",
                Collections.<AgentTool>emptyList()) {
            @Override
            protected JsonNode sendGenerateContentRequest(ObjectNode requestBody) {
                return textResponse("Fallback response from Gemini");
            }
        };

        ClaudeApiService claudeService = new ClaudeApiService(
                "sk-ant-failing-key",
                "claude-sonnet-5-5",
                new ToolExecutorService(Collections.<AgentTool>emptyList()),
                geminiFallback) {
            @Override
            protected com.anthropic.models.messages.Message sendMessage(
                    com.anthropic.models.messages.MessageCreateParams params) {
                throw new RuntimeException("400 Your credit balance is too low");
            }
        };

        ToolCallResult result = claudeService.invokeClaudeBasic("What is an AI agent?");
        assertEquals("Fallback response from Gemini", result.getText());
        assertEquals("gemini-3.5-flash-lite", result.getModel());
    }

    private JsonNode functionCallResponse(String name, ObjectNode args) {
        ObjectNode root = MAPPER.createObjectNode();
        ArrayNode candidates = root.putArray("candidates");
        ObjectNode content = candidates.addObject().putObject("content");
        content.put("role", "model");
        ObjectNode fc = content.putArray("parts").addObject().putObject("functionCall");
        fc.put("name", name);
        fc.set("args", args);
        ObjectNode usage = root.putObject("usageMetadata");
        usage.put("promptTokenCount", 15);
        usage.put("candidatesTokenCount", 6);
        return root;
    }

    private JsonNode textResponse(String text) {
        ObjectNode root = MAPPER.createObjectNode();
        ArrayNode candidates = root.putArray("candidates");
        ObjectNode content = candidates.addObject().putObject("content");
        content.put("role", "model");
        content.putArray("parts").addObject().put("text", text);
        ObjectNode usage = root.putObject("usageMetadata");
        usage.put("promptTokenCount", 15);
        usage.put("candidatesTokenCount", 6);
        return root;
    }
}


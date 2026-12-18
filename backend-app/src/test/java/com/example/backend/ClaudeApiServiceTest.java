package com.example.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.DirectCaller;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlock;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Usage;
import com.example.backend.service.ClaudeApiService;
import com.example.backend.service.ClaudeApiService.ToolCallResult;
import com.example.backend.tools.AgentTool;
import com.example.backend.tools.FileReadTool;
import com.example.backend.tools.FileWriteTool;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClaudeApiServiceTest {

    @TempDir
    Path tempWorkspace;

    @Test
    void invokeClaudeThrowsWhenApiKeyMissing() {
        ClaudeApiService service = new ClaudeApiService("", "claude-sonnet-5-5");
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.invokeClaude("What is an AI agent?")
        );
        assertTrue(ex.getMessage().contains("application.yml"));
    }

    @Test
    void anthropicClientBuildsWithSpringBootDependencies() {
        AnthropicClient client = AnthropicOkHttpClient.builder()
                .apiKey("sk-ant-test-placeholder")
                .build();
        assertEquals("claude-sonnet-5-5", new ClaudeApiService("sk-ant-test-placeholder", "claude-sonnet-5-5").getModel());
        client.close();
    }

    @Test
    void invokeClaudeWithToolsExecutesWriteAndReadLoop() {
        List<AgentTool> tools = Arrays.<AgentTool>asList(
                new FileWriteTool(tempWorkspace.toString()),
                new FileReadTool(tempWorkspace.toString())
        );

        final AtomicInteger callCount = new AtomicInteger(0);
        ClaudeApiService service = new ClaudeApiService("sk-ant-test-placeholder", "claude-sonnet-5-5", tools) {
            @Override
            protected Message sendMessage(MessageCreateParams params) {
                int step = callCount.incrementAndGet();
                if (step == 1) {
                    Map<String, Object> writeArgs = new HashMap<String, Object>();
                    writeArgs.put("path", "sample.txt");
                    writeArgs.put("content", "Tool loop works!");
                    return baseMessage("msg_1", StopReason.TOOL_USE)
                            .addContent(ToolUseBlock.builder()
                                    .id("toolu_1")
                                    .name(FileWriteTool.TOOL_NAME)
                                    .input(JsonValue.from(writeArgs))
                                    .caller(ToolUseBlock.Caller.ofDirect(DirectCaller.builder().build()))
                                    .build())
                            .build();
                }
                if (step == 2) {
                    Map<String, Object> readArgs = new HashMap<String, Object>();
                    readArgs.put("path", "sample.txt");
                    return baseMessage("msg_2", StopReason.TOOL_USE)
                            .addContent(ToolUseBlock.builder()
                                    .id("toolu_2")
                                    .name(FileReadTool.TOOL_NAME)
                                    .input(JsonValue.from(readArgs))
                                    .caller(ToolUseBlock.Caller.ofDirect(DirectCaller.builder().build()))
                                    .build())
                            .build();
                }
                return baseMessage("msg_3", StopReason.END_TURN)
                        .addContent(TextBlock.builder()
                                .text("Verified content: Tool loop works!")
                                .citations(Optional.empty())
                                .build())
                        .build();
            }

            private Message.Builder baseMessage(String id, StopReason stopReason) {
                Usage usage = Usage.builder()
                        .cacheCreation(Optional.empty())
                        .cacheCreationInputTokens(Optional.empty())
                        .cacheReadInputTokens(Optional.empty())
                        .inferenceGeo(Optional.empty())
                        .inputTokens(10L)
                        .outputTokens(20L)
                        .outputTokensDetails(Optional.empty())
                        .serverToolUse(Optional.empty())
                        .serviceTier(Optional.empty())
                        .speed(Optional.empty())
                        .build();
                return Message.builder()
                        .id(id)
                        .model("claude-sonnet-5-5")
                        .container(Optional.empty())
                        .diagnostics(Optional.empty())
                        .stopDetails(Optional.empty())
                        .stopSequence(Optional.empty())
                        .stopReason(stopReason)
                        .usage(usage);
            }
        };

        ToolCallResult result = service.invokeClaudeWithTools("Write and read sample.txt");

        assertEquals("Verified content: Tool loop works!", result.getText());
        assertEquals(2, result.getToolCalls().size());
        assertEquals(FileWriteTool.TOOL_NAME, result.getToolCalls().get(0).getToolName());
        assertFalse(result.getToolCalls().get(0).isError());
        assertEquals(FileReadTool.TOOL_NAME, result.getToolCalls().get(1).getToolName());
        assertEquals("Tool loop works!", result.getToolCalls().get(1).getOutput());
        assertEquals(3, result.getCost().getApiCalls().size());
        assertEquals(30L, result.getCost().getTotalInputTokens());
        assertEquals(60L, result.getCost().getTotalOutputTokens());
    }
}

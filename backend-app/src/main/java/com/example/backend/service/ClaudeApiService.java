package com.example.backend.service;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import com.example.backend.service.CostTrackerService.RequestCostSummary;
import com.example.backend.service.CostTrackerService.RequestTracker;
import com.example.backend.tools.AgentTool;
import com.fasterxml.jackson.core.type.TypeReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Service
public class ClaudeApiService {

    private static final Logger log = LoggerFactory.getLogger(ClaudeApiService.class);

    private static final String DEFAULT_PROMPT = "What is an AI agent?";
    private static final String DEFAULT_TOOLS_PROMPT =
            "Write a short greeting to target/tool-test.txt, read it back, and summarize what you found.";
    private static final String SYSTEM_PROMPT =
            "You are a helpful assistant. When using tools, never invent or fabricate file contents if a tool fails; report the error instead.";
    private static final int MAX_TOOL_ROUNDS = 5;
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<Map<String, Object>>() {
            };

    private final String apiKey;
    private final String model;
    private final ToolExecutorService toolExecutorService;
    private final GeminiApiService geminiApiService;
    private final CostTrackerService costTrackerService;
    private volatile AnthropicClient client;

    public ClaudeApiService(String apiKey, String model) {
        this(apiKey, model, Collections.<AgentTool>emptyList());
    }

    public ClaudeApiService(String apiKey, String model, List<AgentTool> tools) {
        this(apiKey, model, new ToolExecutorService(tools), null, new CostTrackerService());
    }

    public ClaudeApiService(
            String apiKey,
            String model,
            ToolExecutorService toolExecutorService,
            GeminiApiService geminiApiService) {
        this(apiKey, model, toolExecutorService, geminiApiService, new CostTrackerService());
    }

    @Autowired
    public ClaudeApiService(
            @Value("${anthropic.api.key:}") String apiKey,
            @Value("${anthropic.model:claude-sonnet-5-5}") String model,
            ToolExecutorService toolExecutorService,
            GeminiApiService geminiApiService,
            CostTrackerService costTrackerService) {
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = model;
        this.toolExecutorService = toolExecutorService;
        this.geminiApiService = geminiApiService;
        this.costTrackerService = costTrackerService != null ? costTrackerService : new CostTrackerService();
    }

    /**
     * Invokes the Anthropic Claude Messages API, falling back to Gemini if Anthropic fails
     * and a Gemini API key is configured in application.yml.
     */
    public String invokeClaude(String prompt) {
        return invokeClaudeBasic(prompt).getText();
    }

    public ToolCallResult invokeClaudeBasic(String prompt) {
        RequestTracker tracker = costTrackerService.startRequest("/api/claude/ask");
        try {
            log.info("Invoking Anthropic API (model={})", model);
            String text = invokeAnthropicBasic(prompt, tracker);
            RequestCostSummary cost = tracker.finish();
            return new ToolCallResult(text, model, Collections.<ToolExecutionTrace>emptyList(), cost);
        } catch (Exception ex) {
            if (geminiApiService != null && geminiApiService.isConfigured()) {
                log.warn("Anthropic API failed ({}). Falling back to Gemini API (model={}).",
                        ex.getMessage(), geminiApiService.getModel());
                String geminiReply = geminiApiService.invokeGemini(prompt, tracker);
                RequestCostSummary cost = tracker.finish();
                return new ToolCallResult(
                        geminiReply,
                        geminiApiService.getModel(),
                        Collections.<ToolExecutionTrace>emptyList(),
                        cost);
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    /**
     * Invokes Claude with registered local tools (file_read, file_write, run_tests),
     * falling back to Gemini function calling if Anthropic fails.
     */
    public ToolCallResult invokeClaudeWithTools(String prompt) {
        RequestTracker tracker = costTrackerService.startRequest("/api/claude/tools/ask");
        try {
            log.info("Invoking Anthropic API with tools (model={})", model);
            ToolCallResult result = invokeAnthropicWithTools(prompt, tracker);
            RequestCostSummary cost = tracker.finish();
            return new ToolCallResult(result.getText(), result.getModel(), result.getToolCalls(), cost);
        } catch (Exception ex) {
            if (geminiApiService != null && geminiApiService.isConfigured()) {
                log.warn("Anthropic tool call failed ({}). Falling back to Gemini API (model={}).",
                        ex.getMessage(), geminiApiService.getModel());
                ToolCallResult geminiResult = geminiApiService.invokeGeminiWithTools(prompt, tracker);
                RequestCostSummary cost = tracker.finish();
                return new ToolCallResult(
                        geminiResult.getText(),
                        geminiResult.getModel(),
                        geminiResult.getToolCalls(),
                        cost);
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    public String getModel() {
        return model;
    }

    protected Message sendMessage(MessageCreateParams params) {
        return getOrCreateClient().messages().create(params);
    }

    private String invokeAnthropicBasic(String prompt, RequestTracker tracker) {
        validateApiKey();
        String effectivePrompt = StringUtils.hasText(prompt) ? prompt : DEFAULT_PROMPT;

        MessageCreateParams params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(500L)
                .system(SYSTEM_PROMPT)
                .addUserMessage(effectivePrompt)
                .build();

        log.info("[Anthropic Request] model={}, system=\"{}\", prompt=\"{}\"",
                model, SYSTEM_PROMPT, effectivePrompt);
        Message response = sendMessage(params);
        recordAnthropicUsage(tracker, 1, response);
        String text = requireNonEmptyText(response);
        log.info("[Anthropic Response] id={}, stopReason={}, text=\"{}\"",
                response.id(), response.stopReason().map(Object::toString).orElse("unknown"), text);
        return text;
    }

    private ToolCallResult invokeAnthropicWithTools(String prompt, RequestTracker tracker) {
        validateApiKey();
        String effectivePrompt = StringUtils.hasText(prompt) ? prompt : DEFAULT_TOOLS_PROMPT;

        MessageCreateParams.Builder paramsBuilder = MessageCreateParams.builder()
                .model(model)
                .maxTokens(500L)
                .system(SYSTEM_PROMPT)
                .addUserMessage(effectivePrompt);

        List<String> registeredTools = new ArrayList<String>();
        for (AgentTool tool : toolExecutorService.getTools()) {
            paramsBuilder.addTool(tool.toAnthropicTool());
            registeredTools.add(tool.getName());
        }

        List<ToolExecutionTrace> traces = new ArrayList<ToolExecutionTrace>();

        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            MessageCreateParams builtParams = paramsBuilder.build();
            log.info("[Anthropic Round {}/{}] Request | model={}, system=\"{}\", messages={}, tools={}, prompt=\"{}\"",
                    round + 1, MAX_TOOL_ROUNDS, model, SYSTEM_PROMPT,
                    builtParams.messages().size(), registeredTools, effectivePrompt);
            Message response = sendMessage(builtParams);
            recordAnthropicUsage(tracker, round + 1, response);
            List<ToolUseBlock> toolUses = extractToolUses(response);

            if (toolUses.isEmpty()) {
                String finalText = requireNonEmptyText(response);
                log.info("[Anthropic Round {}/{}] Response | id={}, stopReason={}, totalToolCalls={}, text=\"{}\"",
                        round + 1, MAX_TOOL_ROUNDS, response.id(),
                        response.stopReason().map(Object::toString).orElse("unknown"),
                        traces.size(), finalText);
                return new ToolCallResult(finalText, model, traces);
            }

            List<String> requestedDetails = new ArrayList<String>();
            for (ToolUseBlock toolUse : toolUses) {
                requestedDetails.add(toolUse.name() + "(id=" + toolUse.id() + ", input=" + toolUse._input() + ")");
            }
            log.info("[Anthropic Round {}/{}] Response | id={}, stopReason={}, toolCalls={}",
                    round + 1, MAX_TOOL_ROUNDS, response.id(),
                    response.stopReason().map(Object::toString).orElse("unknown"),
                    requestedDetails);

            List<ContentBlockParam> assistantBlocks = response.content().stream()
                    .map(ContentBlock::toParam)
                    .collect(Collectors.toList());
            paramsBuilder.addAssistantMessageOfContentBlockParams(assistantBlocks);

            List<ContentBlockParam> toolResultBlocks = new ArrayList<ContentBlockParam>();
            for (ToolUseBlock toolUse : toolUses) {
                ToolExecutionTrace trace = executeTool(toolUse);
                traces.add(trace);
                toolResultBlocks.add(ContentBlockParam.ofToolResult(
                        ToolResultBlockParam.builder()
                                .toolUseId(toolUse.id())
                                .content(trace.getOutput())
                                .isError(trace.isError())
                                .build()));
            }
            log.info("[Anthropic Round {}/{}] Appending {} tool result(s) for next Anthropic turn",
                    round + 1, MAX_TOOL_ROUNDS, toolResultBlocks.size());
            paramsBuilder.addUserMessageOfContentBlockParams(toolResultBlocks);
        }

        throw new IllegalStateException(
                "Exceeded maximum tool-calling rounds (" + MAX_TOOL_ROUNDS + ").");
    }

    private void recordAnthropicUsage(RequestTracker tracker, int round, Message response) {
        if (tracker == null || response == null || response.usage() == null) {
            return;
        }
        tracker.recordApiCall(
                "anthropic",
                model,
                round,
                response.usage().inputTokens(),
                response.usage().outputTokens());
    }

    private ToolExecutionTrace executeTool(ToolUseBlock toolUse) {
        String toolName = toolUse.name();
        try {
            Map<String, Object> input = toolUse._input().convert(MAP_TYPE);
            return toolExecutorService.execute(toolName, input);
        } catch (Exception ex) {
            return new ToolExecutionTrace(toolName, "Tool execution error: " + ex.getMessage(), true);
        }
    }

    private List<ToolUseBlock> extractToolUses(Message response) {
        return response.content().stream()
                .map(ContentBlock::toolUse)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .collect(Collectors.toList());
    }

    private void validateApiKey() {
        if (!StringUtils.hasText(apiKey)) {
            throw new IllegalStateException(
                    "Anthropic API key is missing. Set 'anthropic.api.key' in application.yml.");
        }
    }

    private String requireNonEmptyText(Message response) {
        String text = extractText(response);
        if (!StringUtils.hasText(text)) {
            throw new IllegalStateException("Claude API returned an empty response.");
        }
        return text;
    }

    private AnthropicClient getOrCreateClient() {
        if (client == null) {
            synchronized (this) {
                if (client == null) {
                    client = AnthropicOkHttpClient.builder()
                            .apiKey(apiKey)
                            .build();
                }
            }
        }
        return client;
    }

    private String extractText(Message response) {
        return response.content().stream()
                .map(ContentBlock::text)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .map(textBlock -> textBlock.text())
                .collect(Collectors.joining("\n"))
                .trim();
    }

    public static final class ToolCallResult {

        private final String text;
        private final String model;
        private final List<ToolExecutionTrace> toolCalls;
        private final RequestCostSummary cost;

        public ToolCallResult(String text, String model, List<ToolExecutionTrace> toolCalls) {
            this(text, model, toolCalls, null);
        }

        public ToolCallResult(
                String text,
                String model,
                List<ToolExecutionTrace> toolCalls,
                RequestCostSummary cost) {
            this.text = text;
            this.model = model;
            this.toolCalls = Collections.unmodifiableList(new ArrayList<ToolExecutionTrace>(toolCalls));
            this.cost = cost;
        }

        public String getText() {
            return text;
        }

        public String getModel() {
            return model;
        }

        public List<ToolExecutionTrace> getToolCalls() {
            return toolCalls;
        }

        public RequestCostSummary getCost() {
            return cost;
        }
    }

    public static final class ToolExecutionTrace {

        private final String toolName;
        private final String output;
        private final boolean error;

        public ToolExecutionTrace(String toolName, String output, boolean error) {
            this.toolName = toolName;
            this.output = output;
            this.error = error;
        }

        public String getToolName() {
            return toolName;
        }

        public String getOutput() {
            return output;
        }

        public boolean isError() {
            return error;
        }
    }
}

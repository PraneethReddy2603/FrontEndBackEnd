package com.example.backend.service;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Tool;
import com.example.backend.service.ClaudeApiService.ToolCallResult;
import com.example.backend.service.ClaudeApiService.ToolExecutionTrace;
import com.example.backend.service.CostTrackerService.RequestCostSummary;
import com.example.backend.service.CostTrackerService.RequestTracker;
import com.example.backend.tools.AgentTool;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

/**
 * Fallback service that invokes the Google Gemini generateContent REST API
 * using the API key and model configured in application.yml.
 */
@Service
public class GeminiApiService {

    private static final Logger log = LoggerFactory.getLogger(GeminiApiService.class);

    private static final String DEFAULT_PROMPT = "What is an AI agent?";
    private static final String DEFAULT_TOOLS_PROMPT =
            "Write a short greeting to target/tool-test.txt, read it back, and summarize what you found.";
    private static final String SYSTEM_PROMPT =
            "You are a helpful assistant. When using tools, never invent or fabricate file contents if a tool fails; report the error instead.";
    private static final String GEMINI_BASE_URL =
            "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final int MAX_TOOL_ROUNDS = 5;
    private static final TypeReference<Map<String, Object>> MAP_TYPE =
            new TypeReference<Map<String, Object>>() {
            };

    private final String apiKey;
    private final String model;
    private final ToolExecutorService toolExecutorService;
    private final CostTrackerService costTrackerService;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;

    public GeminiApiService(String apiKey, String model, List<AgentTool> tools) {
        this(apiKey, model, new ToolExecutorService(tools), new CostTrackerService());
    }

    @Autowired
    public GeminiApiService(
            @Value("${gemini.api.key:}") String apiKey,
            @Value("${gemini.model:gemini-3.5-flash-lite}") String model,
            ToolExecutorService toolExecutorService,
            CostTrackerService costTrackerService) {
        this.apiKey = apiKey != null ? apiKey.trim() : "";
        this.model = StringUtils.hasText(model) ? model.trim() : "gemini-3.5-flash-lite";
        this.toolExecutorService = toolExecutorService;
        this.costTrackerService = costTrackerService != null ? costTrackerService : new CostTrackerService();
        this.objectMapper = new ObjectMapper();
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(15000);
        requestFactory.setReadTimeout(60000);
        this.restTemplate = new RestTemplate(requestFactory);
    }

    public boolean isConfigured() {
        return StringUtils.hasText(apiKey);
    }

    public String getModel() {
        return model;
    }

    public String invokeGemini(String prompt) {
        RequestTracker tracker = costTrackerService.startRequest("gemini-basic");
        String text = invokeGemini(prompt, tracker);
        tracker.finish();
        return text;
    }

    public String invokeGemini(String prompt, RequestTracker tracker) {
        validateApiKey();
        String effectivePrompt = StringUtils.hasText(prompt) ? prompt : DEFAULT_PROMPT;

        ObjectNode requestBody = createBaseRequest(effectivePrompt);
        log.info("[Gemini Basic] Request input | model={}, payload={}", model, requestBody);
        JsonNode responseJson = sendGenerateContentRequest(requestBody);
        log.info("[Gemini Basic] Raw response | model={}, response={}", model, responseJson);
        recordGeminiUsage(tracker, 1, responseJson);
        String text = requireNonEmptyText(extractCandidateContent(responseJson));
        log.info("[Gemini Basic] Extracted text | model={}, text=\"{}\"", model, text);
        return text;
    }

    public ToolCallResult invokeGeminiWithTools(String prompt) {
        RequestTracker tracker = costTrackerService.startRequest("gemini-tools");
        ToolCallResult result = invokeGeminiWithTools(prompt, tracker);
        RequestCostSummary summary = tracker.finish();
        return new ToolCallResult(result.getText(), result.getModel(), result.getToolCalls(), summary);
    }

    public ToolCallResult invokeGeminiWithTools(String prompt, RequestTracker tracker) {
        validateApiKey();
        String effectivePrompt = StringUtils.hasText(prompt) ? prompt : DEFAULT_TOOLS_PROMPT;

        ObjectNode requestBody = createBaseRequest(effectivePrompt);
        ArrayNode contents = (ArrayNode) requestBody.get("contents");
        ArrayNode declarations = buildFunctionDeclarations();
        if (declarations.size() > 0) {
            ArrayNode toolsArray = requestBody.putArray("tools");
            toolsArray.addObject().set("functionDeclarations", declarations);
        }

        List<ToolExecutionTrace> traces = new ArrayList<ToolExecutionTrace>();

        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            log.info("[Gemini Round {}/{}] Request input | model={}, payload={}",
                    round + 1, MAX_TOOL_ROUNDS, model, requestBody);

            JsonNode responseJson = sendGenerateContentRequest(requestBody);
            log.info("[Gemini Round {}/{}] Raw response | model={}, response={}",
                    round + 1, MAX_TOOL_ROUNDS, model, responseJson);
            recordGeminiUsage(tracker, round + 1, responseJson);

            JsonNode modelContent = extractCandidateContent(responseJson);
            List<JsonNode> functionCalls = extractFunctionCalls(modelContent);

            if (functionCalls.isEmpty()) {
                String finalText = requireNonEmptyText(modelContent);
                log.info("[Gemini Round {}/{}] Final response (no tool calls) | totalToolCalls={}, text=\"{}\"",
                        round + 1, MAX_TOOL_ROUNDS, traces.size(), finalText);
                return new ToolCallResult(finalText, model, traces);
            }

            log.info("[Gemini Round {}/{}] Gemini requested {} functionCall(s): {}",
                    round + 1, MAX_TOOL_ROUNDS, functionCalls.size(), functionCalls);

            contents.add(modelContent.deepCopy());

            ObjectNode functionTurn = objectMapper.createObjectNode();
            functionTurn.put("role", "user");
            ArrayNode functionParts = functionTurn.putArray("parts");

            for (JsonNode call : functionCalls) {
                String toolName = call.path("name").asText("");
                Map<String, Object> args = convertArgs(call.get("args"));
                ToolExecutionTrace trace = toolExecutorService.execute(toolName, args);
                traces.add(trace);

                ObjectNode responsePart = functionParts.addObject().putObject("functionResponse");
                responsePart.put("name", toolName);
                ObjectNode payload = responsePart.putObject("response");
                if (trace.isError()) {
                    payload.put("error", trace.getOutput());
                } else {
                    payload.put("output", trace.getOutput());
                }
            }

            contents.add(functionTurn);
            log.info("[Gemini Round {}/{}] Appended functionResponse turn={}",
                    round + 1, MAX_TOOL_ROUNDS, functionTurn);
        }

        throw new IllegalStateException(
                "Gemini exceeded maximum tool-calling rounds (" + MAX_TOOL_ROUNDS + ").");
    }

    protected JsonNode sendGenerateContentRequest(ObjectNode requestBody) {
        String url = GEMINI_BASE_URL + model + ":generateContent";
        try {
            String json = objectMapper.writeValueAsString(requestBody);
            log.info("[Gemini HTTP] POST {} | body={}", url, json);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("x-goog-api-key", apiKey);

            HttpEntity<String> entity = new HttpEntity<String>(json, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(url, entity, String.class);
            String responseBody = response.getBody();
            log.info("[Gemini HTTP] Status {} | body={}", response.getStatusCodeValue(), responseBody);
            return objectMapper.readTree(responseBody);
        } catch (HttpStatusCodeException ex) {
            log.warn("[Gemini HTTP Error] Status {} | body={}",
                    ex.getRawStatusCode(), ex.getResponseBodyAsString());
            throw new IllegalStateException(
                    "Gemini API error (" + ex.getRawStatusCode() + "): "
                            + extractErrorMessage(ex.getResponseBodyAsString()),
                    ex);
        } catch (Exception ex) {
            log.warn("[Gemini HTTP Error] Failed to call Gemini API: {}", ex.getMessage());
            throw new IllegalStateException("Failed to call Gemini API: " + ex.getMessage(), ex);
        }
    }

    private void recordGeminiUsage(RequestTracker tracker, int round, JsonNode responseJson) {
        if (tracker == null || responseJson == null) {
            return;
        }
        JsonNode usage = responseJson.path("usageMetadata");
        long inputTokens = usage.path("promptTokenCount").asLong(0L);
        long outputTokens = usage.path("candidatesTokenCount").asLong(0L)
                + usage.path("thoughtsTokenCount").asLong(0L);
        tracker.recordApiCall("gemini", model, round, inputTokens, outputTokens);
    }

    private ObjectNode createBaseRequest(String userPrompt) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode systemInstruction = root.putObject("systemInstruction");
        systemInstruction.putArray("parts").addObject().put("text", SYSTEM_PROMPT);

        ArrayNode contents = root.putArray("contents");
        ObjectNode userTurn = contents.addObject();
        userTurn.put("role", "user");
        userTurn.putArray("parts").addObject().put("text", userPrompt);
        return root;
    }

    private ArrayNode buildFunctionDeclarations() {
        ArrayNode declarations = objectMapper.createArrayNode();
        for (AgentTool tool : toolExecutorService.getTools()) {
            ObjectNode decl = declarations.addObject();
            decl.put("name", tool.getName());
            decl.put("description", tool.getDescription());

            Tool.InputSchema schema = tool.getInputSchema();
            ObjectNode parameters = decl.putObject("parameters");
            parameters.put("type", "OBJECT");

            ObjectNode propertiesNode = parameters.putObject("properties");
            if (schema.properties().isPresent()) {
                for (Map.Entry<String, JsonValue> entry : schema.properties().get()._additionalProperties().entrySet()) {
                    Map<String, Object> propMap = entry.getValue().convert(MAP_TYPE);
                    ObjectNode targetProp = propertiesNode.putObject(entry.getKey());
                    String rawType = propMap != null && propMap.get("type") != null
                            ? String.valueOf(propMap.get("type")).toUpperCase(Locale.ROOT)
                            : "STRING";
                    targetProp.put("type", rawType);
                    if (propMap != null && propMap.get("description") != null) {
                        targetProp.put("description", String.valueOf(propMap.get("description")));
                    }
                }
            }

            if (schema.required().isPresent() && !schema.required().get().isEmpty()) {
                ArrayNode requiredNode = parameters.putArray("required");
                for (String req : schema.required().get()) {
                    requiredNode.add(req);
                }
            }
        }
        return declarations;
    }

    private JsonNode extractCandidateContent(JsonNode responseJson) {
        JsonNode candidates = responseJson.path("candidates");
        if (!candidates.isArray() || candidates.size() == 0) {
            throw new IllegalStateException("Gemini API returned no candidates.");
        }
        return candidates.get(0).path("content");
    }

    private List<JsonNode> extractFunctionCalls(JsonNode contentNode) {
        List<JsonNode> calls = new ArrayList<JsonNode>();
        JsonNode parts = contentNode.path("parts");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (part.hasNonNull("functionCall")) {
                    calls.add(part.get("functionCall"));
                }
            }
        }
        return calls;
    }

    private String requireNonEmptyText(JsonNode contentNode) {
        StringBuilder sb = new StringBuilder();
        JsonNode parts = contentNode.path("parts");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (part.hasNonNull("text")) {
                    if (sb.length() > 0) {
                        sb.append("\n");
                    }
                    sb.append(part.get("text").asText());
                }
            }
        }
        String text = sb.toString().trim();
        if (!StringUtils.hasText(text)) {
            throw new IllegalStateException("Gemini API returned an empty response.");
        }
        return text;
    }

    private Map<String, Object> convertArgs(JsonNode argsNode) {
        if (argsNode == null || argsNode.isNull()) {
            return Collections.emptyMap();
        }
        return objectMapper.convertValue(argsNode, MAP_TYPE);
    }

    private String extractErrorMessage(String bodyString) {
        if (!StringUtils.hasText(bodyString)) {
            return "Empty error body";
        }
        try {
            JsonNode root = objectMapper.readTree(bodyString);
            String message = root.path("error").path("message").asText();
            return StringUtils.hasText(message) ? message : bodyString;
        } catch (IOException ignored) {
            return bodyString;
        }
    }

    private void validateApiKey() {
        if (!isConfigured()) {
            throw new IllegalStateException(
                    "Gemini API key is missing. Set 'gemini.api.key' in application.yml.");
        }
    }
}

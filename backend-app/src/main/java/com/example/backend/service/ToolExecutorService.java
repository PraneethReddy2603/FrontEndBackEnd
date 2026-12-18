package com.example.backend.service;

import com.example.backend.service.ClaudeApiService.ToolExecutionTrace;
import com.example.backend.tools.AgentTool;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Shared registry and safe executor for local AgentTool beans.
 */
@Component
public class ToolExecutorService {

    private static final Logger log = LoggerFactory.getLogger(ToolExecutorService.class);
    private static final int LOG_PREVIEW_LIMIT = 200;

    private final Map<String, AgentTool> toolRegistry;

    @Autowired
    public ToolExecutorService(List<AgentTool> tools) {
        Map<String, AgentTool> registry = new LinkedHashMap<String, AgentTool>();
        if (tools != null) {
            for (AgentTool tool : tools) {
                registry.put(tool.getName(), tool);
            }
        }
        this.toolRegistry = Collections.unmodifiableMap(registry);
    }

    public Collection<AgentTool> getTools() {
        return toolRegistry.values();
    }

    public ToolExecutionTrace execute(String toolName, Map<String, Object> input) {
        Map<String, Object> safeInput = input != null ? input : Collections.<String, Object>emptyMap();
        log.info("[Tool] Executing '{}' with args={}", toolName, safeInput);

        AgentTool tool = toolRegistry.get(toolName);
        if (tool == null) {
            log.warn("[Tool] Unknown tool requested: '{}'", toolName);
            return new ToolExecutionTrace(toolName, "Unknown tool: " + toolName, true);
        }
        try {
            String output = tool.execute(safeInput);
            log.info("[Tool] '{}' succeeded: {}", toolName, preview(output));
            return new ToolExecutionTrace(toolName, output, false);
        } catch (Exception ex) {
            log.warn("[Tool] '{}' failed: {}", toolName, ex.getMessage());
            return new ToolExecutionTrace(toolName, "Tool execution error: " + ex.getMessage(), true);
        }
    }

    private String preview(String text) {
        if (text == null) {
            return "";
        }
        String singleLine = text.replace("\r", " ").replace("\n", " ");
        return singleLine.length() > LOG_PREVIEW_LIMIT
                ? singleLine.substring(0, LOG_PREVIEW_LIMIT) + "..."
                : singleLine;
    }
}

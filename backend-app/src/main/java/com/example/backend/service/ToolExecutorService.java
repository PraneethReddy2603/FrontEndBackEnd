package com.example.backend.service;

import com.example.backend.service.ClaudeApiService.ToolExecutionTrace;
import com.example.backend.tools.AgentTool;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Shared registry and safe executor for local AgentTool beans.
 */
@Component
public class ToolExecutorService {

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
        AgentTool tool = toolRegistry.get(toolName);
        if (tool == null) {
            return new ToolExecutionTrace(toolName, "Unknown tool: " + toolName, true);
        }
        try {
            String output = tool.execute(input != null ? input : Collections.<String, Object>emptyMap());
            return new ToolExecutionTrace(toolName, output, false);
        } catch (Exception ex) {
            return new ToolExecutionTrace(toolName, "Tool execution error: " + ex.getMessage(), true);
        }
    }
}


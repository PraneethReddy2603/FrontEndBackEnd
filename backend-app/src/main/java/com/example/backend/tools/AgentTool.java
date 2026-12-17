package com.example.backend.tools;

import com.anthropic.models.messages.Tool;
import java.util.Map;

/**
 * Contract for local tools exposed to Claude via Anthropic tool calling.
 * Every tool explicitly defines its name, description, and input JSON schema.
 */
public interface AgentTool {

    String getName();

    String getDescription();

    Tool.InputSchema getInputSchema();

    default Tool toAnthropicTool() {
        return Tool.builder()
                .name(getName())
                .description(getDescription())
                .inputSchema(getInputSchema())
                .build();
    }

    String execute(Map<String, Object> input) throws Exception;
}

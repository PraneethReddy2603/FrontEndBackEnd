package com.example.backend.tools;

import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Tool;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import org.springframework.util.StringUtils;

/**
 * Shared path resolution and JSON schema helpers for local workspace tools.
 */
final class ToolSupport {

    private ToolSupport() {
    }

    static Path resolveWorkspacePath(String workspaceDir, String requestedPath) {
        if (!StringUtils.hasText(requestedPath)) {
            throw new IllegalArgumentException("Input parameter 'path' is required.");
        }
        Path root = Paths.get(workspaceDir).toAbsolutePath().normalize();
        Path resolved = root.resolve(requestedPath).normalize();
        if (!resolved.startsWith(root)) {
            throw new IllegalArgumentException("Access denied: path escapes workspace root.");
        }
        return resolved;
    }

    static String requireString(Map<String, Object> input, String key) {
        Object value = input != null ? input.get(key) : null;
        if (value == null || !StringUtils.hasText(String.valueOf(value))) {
            throw new IllegalArgumentException("Missing required string parameter: " + key);
        }
        return String.valueOf(value);
    }

    static String optionalString(Map<String, Object> input, String key) {
        Object value = input != null ? input.get(key) : null;
        return value != null ? String.valueOf(value) : null;
    }

    static JsonValue stringPropertySchema(String description) {
        Map<String, Object> prop = new HashMap<String, Object>();
        prop.put("type", "string");
        prop.put("description", description);
        return JsonValue.from(prop);
    }

    static Tool.InputSchema buildSchema(
            Tool.InputSchema.Properties properties,
            String... requiredFields) {
        Tool.InputSchema.Builder schemaBuilder = Tool.InputSchema.builder()
                .properties(properties);
        for (String field : requiredFields) {
            schemaBuilder.addRequired(field);
        }
        return schemaBuilder.build();
    }
}


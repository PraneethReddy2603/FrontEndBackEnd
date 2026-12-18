package com.example.backend.tools;

import com.anthropic.models.messages.Tool;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Tool that reads a UTF-8 file inside the configured workspace directory.
 */
@Component
public class FileReadTool implements AgentTool {

    public static final String TOOL_NAME = "file_read";
    private static final int MAX_CHARS = 65536;

    private final String workspaceDir;

    public FileReadTool(@Value("${app.tools.workspace-dir:.}") String workspaceDir) {
        this.workspaceDir = workspaceDir;
    }

    @Override
    public String getName() {
        return TOOL_NAME;
    }

    @Override
    public String getDescription() {
        return "Read the contents of a file inside the project workspace.";
    }

    @Override
    public Tool.InputSchema getInputSchema() {
        Tool.InputSchema.Properties properties = Tool.InputSchema.Properties.builder()
                .putAdditionalProperty(
                        "path",
                        ToolSupport.stringPropertySchema("Relative path to the file inside the workspace."))
                .build();

        return ToolSupport.buildSchema(properties, "path");
    }

    @Override
    public String execute(Map<String, Object> input) throws Exception {
        String requestedPath = ToolSupport.requireString(input, "path");
        Path target = ToolSupport.resolveWorkspacePath(workspaceDir, requestedPath);
        if (!Files.exists(target) || Files.isDirectory(target)) {
            throw new IllegalArgumentException(
                    "File does not exist: " + requestedPath + " (resolved path: " + target + ")");
        }
        String content = new String(Files.readAllBytes(target), StandardCharsets.UTF_8);
        if (content.length() > MAX_CHARS) {
            return content.substring(0, MAX_CHARS) + "\n...[truncated]";
        }
        return content;
    }
}


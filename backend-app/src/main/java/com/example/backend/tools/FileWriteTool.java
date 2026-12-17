package com.example.backend.tools;

import com.anthropic.models.messages.Tool;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Tool that writes UTF-8 content to a file inside the configured workspace directory.
 */
@Component
public class FileWriteTool implements AgentTool {

    public static final String TOOL_NAME = "file_write";

    private final String workspaceDir;

    public FileWriteTool(@Value("${app.tools.workspace-dir:.}") String workspaceDir) {
        this.workspaceDir = workspaceDir;
    }

    @Override
    public String getName() {
        return TOOL_NAME;
    }

    @Override
    public String getDescription() {
        return "Create or overwrite a file inside the project workspace.";
    }

    @Override
    public Tool.InputSchema getInputSchema() {
        Tool.InputSchema.Properties properties = Tool.InputSchema.Properties.builder()
                .putAdditionalProperty(
                        "path",
                        ToolSupport.stringPropertySchema("Relative path of the file to write inside the workspace."))
                .putAdditionalProperty(
                        "content",
                        ToolSupport.stringPropertySchema("UTF-8 text content to write to the file."))
                .build();

        return ToolSupport.buildSchema(properties, "path", "content");
    }

    @Override
    public String execute(Map<String, Object> input) throws Exception {
        String requestedPath = ToolSupport.requireString(input, "path");
        Object rawContent = input != null ? input.get("content") : null;
        if (rawContent == null) {
            throw new IllegalArgumentException("Missing required string parameter: content");
        }
        String content = String.valueOf(rawContent);

        Path target = ToolSupport.resolveWorkspacePath(workspaceDir, requestedPath);
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        Files.write(target, bytes);
        return "Wrote " + bytes.length + " bytes to " + requestedPath;
    }
}


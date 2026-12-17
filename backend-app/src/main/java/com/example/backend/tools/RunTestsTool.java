package com.example.backend.tools;

import com.anthropic.models.messages.Tool;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Tool that executes Maven unit tests inside the configured workspace directory.
 */
@Component
public class RunTestsTool implements AgentTool {

    public static final String TOOL_NAME = "run_tests";
    private static final Pattern SAFE_TEST_FILTER = Pattern.compile("^[A-Za-z0-9_.*#,$]+$");
    private static final long TIMEOUT_SECONDS = 60L;
    private static final int MAX_OUTPUT_CHARS = 8000;

    private final String workspaceDir;

    public RunTestsTool(@Value("${app.tools.workspace-dir:.}") String workspaceDir) {
        this.workspaceDir = workspaceDir;
    }

    @Override
    public String getName() {
        return TOOL_NAME;
    }

    @Override
    public String getDescription() {
        return "Run Maven tests in the backend workspace and return the exit code and output.";
    }

    @Override
    public Tool.InputSchema getInputSchema() {
        Tool.InputSchema.Properties properties = Tool.InputSchema.Properties.builder()
                .putAdditionalProperty(
                        "testFilter",
                        ToolSupport.stringPropertySchema(
                                "Optional Maven -Dtest filter (e.g. ClaudeApiServiceTest)."))
                .build();

        return ToolSupport.buildSchema(properties);
    }

    @Override
    public String execute(Map<String, Object> input) throws Exception {
        String testFilter = ToolSupport.optionalString(input, "testFilter");
        List<String> command = buildCommand(testFilter);

        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(new File(workspaceDir));
        builder.redirectErrorStream(true);

        Process process = builder.start();
        String output = readStream(process.getInputStream());
        boolean finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
            throw new IllegalStateException("Test run timed out after " + TIMEOUT_SECONDS + " seconds.");
        }

        int exitCode = process.exitValue();
        String trimmedOutput = output.length() > MAX_OUTPUT_CHARS
                ? "...[truncated]\n" + output.substring(output.length() - MAX_OUTPUT_CHARS)
                : output;

        return "Exit code: " + exitCode + "\n" + trimmedOutput;
    }

    List<String> buildCommand(String testFilter) {
        List<String> command = new ArrayList<String>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        command.add(os.contains("win") ? "mvn.cmd" : "mvn");
        command.add("test");

        if (StringUtils.hasText(testFilter)) {
            String trimmed = testFilter.trim();
            if (!SAFE_TEST_FILTER.matcher(trimmed).matches()) {
                throw new IllegalArgumentException("Invalid testFilter format: " + testFilter);
            }
            command.add("-Dtest=" + trimmed);
        }
        return command;
    }

    private String readStream(InputStream stream) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int read;
        while ((read = stream.read(chunk)) != -1) {
            buffer.write(chunk, 0, read);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }
}


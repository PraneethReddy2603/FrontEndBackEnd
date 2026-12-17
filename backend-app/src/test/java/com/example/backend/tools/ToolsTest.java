package com.example.backend.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.anthropic.models.messages.Tool;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolsTest {

    @TempDir
    Path tempWorkspace;

    @Test
    void fileWriteAndFileReadRoundTripInsideWorkspace() throws Exception {
        FileWriteTool writeTool = new FileWriteTool(tempWorkspace.toString());
        FileReadTool readTool = new FileReadTool(tempWorkspace.toString());

        Map<String, Object> writeInput = new HashMap<String, Object>();
        writeInput.put("path", "notes/hello.txt");
        writeInput.put("content", "Hello from tool test!");

        String writeResult = writeTool.execute(writeInput);
        assertTrue(writeResult.contains("notes/hello.txt"));

        Map<String, Object> readInput = new HashMap<String, Object>();
        readInput.put("path", "notes/hello.txt");

        String readResult = readTool.execute(readInput);
        assertEquals("Hello from tool test!", readResult);
    }

    @Test
    void fileToolsRejectPathTraversal() {
        FileReadTool readTool = new FileReadTool(tempWorkspace.toString());
        FileWriteTool writeTool = new FileWriteTool(tempWorkspace.toString());

        Map<String, Object> readInput = new HashMap<String, Object>();
        readInput.put("path", "../outside.txt");
        assertThrows(IllegalArgumentException.class, () -> readTool.execute(readInput));

        Map<String, Object> writeInput = new HashMap<String, Object>();
        writeInput.put("path", "../outside.txt");
        writeInput.put("content", "bad");
        assertThrows(IllegalArgumentException.class, () -> writeTool.execute(writeInput));
    }

    @Test
    void runTestsToolBuildsSafeMavenCommand() {
        RunTestsTool runTestsTool = new RunTestsTool(tempWorkspace.toString());

        List<String> defaultCmd = runTestsTool.buildCommand(null);
        assertEquals(2, defaultCmd.size());
        assertEquals("test", defaultCmd.get(1));

        List<String> filteredCmd = runTestsTool.buildCommand("ClaudeApiServiceTest");
        assertEquals(3, filteredCmd.size());
        assertEquals("-Dtest=ClaudeApiServiceTest", filteredCmd.get(2));

        assertThrows(
                IllegalArgumentException.class,
                () -> runTestsTool.buildCommand("Test && calc.exe"));
    }

    @Test
    void toolsExposeNameDescriptionAndInputSchema() {
        FileReadTool readTool = new FileReadTool(tempWorkspace.toString());
        FileWriteTool writeTool = new FileWriteTool(tempWorkspace.toString());
        RunTestsTool runTestsTool = new RunTestsTool(tempWorkspace.toString());

        Tool readDef = readTool.toAnthropicTool().validate();
        assertEquals("file_read", readDef.name());
        assertTrue(readDef.description().isPresent());
        assertTrue(readDef.inputSchema().properties().isPresent());
        assertEquals(1, readDef.inputSchema().required().get().size());

        Tool writeDef = writeTool.toAnthropicTool().validate();
        assertEquals("file_write", writeDef.name());
        assertTrue(writeDef.description().isPresent());
        assertEquals(2, writeDef.inputSchema().required().get().size());

        Tool runDef = runTestsTool.toAnthropicTool().validate();
        assertEquals("run_tests", runDef.name());
        assertTrue(runDef.description().isPresent());
        assertTrue(runDef.inputSchema().properties().isPresent());
    }
}


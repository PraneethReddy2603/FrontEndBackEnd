package com.example.backend.controller;

import com.example.backend.service.ClaudeApiService;
import com.example.backend.service.ClaudeApiService.ToolCallResult;
import com.example.backend.service.CostTrackerService;
import com.example.backend.service.CostTrackerService.SessionCostSnapshot;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Callable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/claude")
@CrossOrigin(origins = "${app.cors.allowed-origins:http://localhost:3000}")
public class ClaudeController {

    private static final Logger log = LoggerFactory.getLogger(ClaudeController.class);

    private final ClaudeApiService claudeApiService;
    private final CostTrackerService costTrackerService;

    public ClaudeController(
            ClaudeApiService claudeApiService,
            CostTrackerService costTrackerService) {
        this.claudeApiService = claudeApiService;
        this.costTrackerService = costTrackerService;
    }

    @GetMapping("/health")
    public ResponseEntity<Map<String, String>> health() {
        Map<String, String> payload = new HashMap<String, String>();
        payload.put("status", "ok");
        payload.put("model", claudeApiService.getModel());
        return ResponseEntity.ok(payload);
    }

    @GetMapping("/costs")
    public ResponseEntity<SessionCostSnapshot> costs() {
        return ResponseEntity.ok(costTrackerService.getSessionSnapshot());
    }

    @PostMapping("/ask")
    public ResponseEntity<Map<String, Object>> askClaude(
            @RequestBody(required = false) Map<String, String> requestBody) {
        String prompt = requestBody != null ? requestBody.get("prompt") : null;
        log.info("Received POST /api/claude/ask | inputPrompt={}", prompt);
        return executeWithErrorHandling(() -> {
            ToolCallResult result = claudeApiService.invokeClaudeBasic(prompt);
            Map<String, Object> payload = new HashMap<String, Object>();
            payload.put("text", result.getText());
            payload.put("model", result.getModel());
            if (result.getCost() != null) {
                payload.put("cost", result.getCost());
            }
            log.info("Responding POST /api/claude/ask | model={}, responseText={}",
                    result.getModel(), result.getText());
            return payload;
        });
    }

    @PostMapping("/tools/ask")
    public ResponseEntity<Map<String, Object>> askClaudeWithTools(
            @RequestBody(required = false) Map<String, String> requestBody) {
        String prompt = requestBody != null ? requestBody.get("prompt") : null;
        log.info("Received POST /api/claude/tools/ask | inputPrompt={}", prompt);
        return executeWithErrorHandling(() -> {
            ToolCallResult result = claudeApiService.invokeClaudeWithTools(prompt);
            Map<String, Object> payload = new HashMap<String, Object>();
            payload.put("text", result.getText());
            payload.put("model", result.getModel());
            payload.put("toolCalls", result.getToolCalls());
            if (result.getCost() != null) {
                payload.put("cost", result.getCost());
            }
            log.info("Responding POST /api/claude/tools/ask | model={}, toolCalls={}, responseText={}",
                    result.getModel(), result.getToolCalls().size(), result.getText());
            return payload;
        });
    }

    private ResponseEntity<Map<String, Object>> executeWithErrorHandling(
            Callable<Map<String, Object>> action) {
        try {
            return ResponseEntity.ok(action.call());
        } catch (IllegalStateException ex) {
            Map<String, Object> error = new HashMap<String, Object>();
            error.put("error", ex.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(error);
        } catch (Exception ex) {
            Map<String, Object> error = new HashMap<String, Object>();
            error.put("error", "Failed to invoke Claude API: " + ex.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(error);
        }
    }
}

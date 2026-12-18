package com.example.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.backend.service.CostTrackerService;
import com.example.backend.service.CostTrackerService.ModelRate;
import com.example.backend.service.CostTrackerService.RequestCostSummary;
import com.example.backend.service.CostTrackerService.RequestTracker;
import com.example.backend.service.CostTrackerService.SessionCostSnapshot;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CostTrackerServiceTest {

    @TempDir
    Path tempDir;

    @Test
    void tracksPerApiCallAndPerRequestAndSessionTotals() throws Exception {
        Path csvFile = tempDir.resolve("target/cost-tracker.csv");

        CostTrackerService trackerService = new CostTrackerService();
        trackerService.setCsvPath(csvFile.toString());
        Map<String, ModelRate> rates = new HashMap<String, ModelRate>();

        ModelRate claudeRate = new ModelRate();
        claudeRate.setInputPerMillion(new BigDecimal("3.00"));
        claudeRate.setOutputPerMillion(new BigDecimal("15.00"));
        rates.put("claude-sonnet-5-5", claudeRate);

        ModelRate geminiRate = new ModelRate();
        geminiRate.setInputPerMillion(new BigDecimal("0.10"));
        geminiRate.setOutputPerMillion(new BigDecimal("0.40"));
        rates.put("gemini-3.5-flash-lite", geminiRate);

        trackerService.setModels(rates);

        RequestTracker req1 = trackerService.startRequest("/api/claude/tools/ask");
        req1.recordApiCall("gemini", "gemini-3.5-flash-lite", 1, 1000L, 500L);
        req1.recordApiCall("gemini", "gemini-3.5-flash-lite", 2, 1500L, 250L);
        RequestCostSummary summary1 = req1.finish();

        // Call 1: (1000 * 0.10 + 500 * 0.40) / 1e6 = 0.00030000
        // Call 2: (1500 * 0.10 + 250 * 0.40) / 1e6 = 0.00025000
        assertEquals(2, summary1.getApiCalls().size());
        assertEquals(new BigDecimal("0.00030000"), summary1.getApiCalls().get(0).getTotalCostUsd());
        assertEquals(new BigDecimal("0.00025000"), summary1.getApiCalls().get(1).getTotalCostUsd());
        assertEquals(2500L, summary1.getTotalInputTokens());
        assertEquals(750L, summary1.getTotalOutputTokens());
        assertEquals(3250L, summary1.getTotalTokens());
        assertEquals(new BigDecimal("0.00055000"), summary1.getTotalCostUsd());

        RequestTracker req2 = trackerService.startRequest("/api/claude/ask");
        req2.recordApiCall("anthropic", "claude-sonnet-5-5", 1, 1000L, 100L);
        RequestCostSummary summary2 = req2.finish();

        // Call 1: (1000 * 3.00 + 100 * 15.00) / 1e6 = 0.00450000
        assertEquals(new BigDecimal("0.00450000"), summary2.getTotalCostUsd());

        SessionCostSnapshot session = trackerService.getSessionSnapshot();
        assertEquals(2L, session.getTotalRequests());
        assertEquals(3L, session.getTotalApiCalls());
        assertEquals(3500L, session.getTotalInputTokens());
        assertEquals(850L, session.getTotalOutputTokens());
        assertEquals(new BigDecimal("0.00505000"), session.getTotalCostUsd());
        assertEquals(2, session.getRecentRequests().size());

        assertTrue(Files.exists(csvFile));
        List<String> lines = Files.readAllLines(csvFile, StandardCharsets.UTF_8);
        // 1 header + 2 API_CALL + 1 REQUEST_TOTAL (req1) + 1 API_CALL + 1 REQUEST_TOTAL (req2) = 6 lines
        assertEquals(6, lines.size());
        assertTrue(lines.get(0).startsWith("timestamp,record_type,request_id,endpoint,round,provider,model,"));
        assertTrue(lines.get(1).contains(",API_CALL,"));
        assertTrue(lines.get(3).contains(",REQUEST_TOTAL,"));
        assertTrue(lines.get(3).contains("0.00055000"));
        assertTrue(lines.get(5).contains("0.00450000"));
    }
}


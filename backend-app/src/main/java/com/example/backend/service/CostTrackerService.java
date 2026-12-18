package com.example.backend.service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * Tracks token usage and USD cost per individual LLM API call and per HTTP request,
 * logging to console and appending records to a CSV file in target/.
 */
@Service
@ConfigurationProperties(prefix = "app.cost")
public class CostTrackerService {

    private static final Logger log = LoggerFactory.getLogger(CostTrackerService.class);
    private static final BigDecimal ONE_MILLION = new BigDecimal("1000000");
    private static final int COST_SCALE = 8;
    private static final int MAX_HISTORY = 50;
    private static final String CSV_HEADER =
            "timestamp,record_type,request_id,endpoint,round,provider,model,"
                    + "input_tokens,output_tokens,total_tokens,input_cost_usd,output_cost_usd,total_cost_usd\n";

    private String csvPath = "target/cost-tracker.csv";
    private BigDecimal defaultInputPerMillion = new BigDecimal("1.00");
    private BigDecimal defaultOutputPerMillion = new BigDecimal("3.00");
    private Map<String, ModelRate> models = new HashMap<String, ModelRate>();

    private final Deque<RequestCostSummary> recentRequests = new ConcurrentLinkedDeque<RequestCostSummary>();
    private final Object csvLock = new Object();
    private long totalRequestCount = 0L;
    private long totalApiCallCount = 0L;
    private long totalInputTokens = 0L;
    private long totalOutputTokens = 0L;
    private BigDecimal cumulativeCostUsd = BigDecimal.ZERO.setScale(COST_SCALE, RoundingMode.HALF_UP);

    public RequestTracker startRequest(String endpoint) {
        return new RequestTracker(UUID.randomUUID().toString().substring(0, 8), endpoint);
    }

    public ApiCallCostRecord calculateCallCost(
            String provider,
            String model,
            int round,
            long inputTokens,
            long outputTokens) {
        long safeInput = Math.max(0L, inputTokens);
        long safeOutput = Math.max(0L, outputTokens);
        ModelRate rate = resolveRate(model);

        BigDecimal inputCost = BigDecimal.valueOf(safeInput)
                .multiply(rate.getInputPerMillion())
                .divide(ONE_MILLION, COST_SCALE, RoundingMode.HALF_UP);
        BigDecimal outputCost = BigDecimal.valueOf(safeOutput)
                .multiply(rate.getOutputPerMillion())
                .divide(ONE_MILLION, COST_SCALE, RoundingMode.HALF_UP);
        BigDecimal totalCost = inputCost.add(outputCost).setScale(COST_SCALE, RoundingMode.HALF_UP);

        return new ApiCallCostRecord(
                provider,
                model,
                round,
                safeInput,
                safeOutput,
                safeInput + safeOutput,
                inputCost,
                outputCost,
                totalCost);
    }

    public synchronized SessionCostSnapshot getSessionSnapshot() {
        List<RequestCostSummary> history = new ArrayList<RequestCostSummary>(recentRequests);
        return new SessionCostSnapshot(
                totalRequestCount,
                totalApiCallCount,
                totalInputTokens,
                totalOutputTokens,
                totalInputTokens + totalOutputTokens,
                cumulativeCostUsd,
                history);
    }

    private synchronized void recordCompletedRequest(RequestCostSummary summary) {
        totalRequestCount++;
        totalApiCallCount += summary.getApiCalls().size();
        totalInputTokens += summary.getTotalInputTokens();
        totalOutputTokens += summary.getTotalOutputTokens();
        cumulativeCostUsd = cumulativeCostUsd.add(summary.getTotalCostUsd())
                .setScale(COST_SCALE, RoundingMode.HALF_UP);

        recentRequests.addFirst(summary);
        while (recentRequests.size() > MAX_HISTORY) {
            recentRequests.removeLast();
        }
    }

    private void appendCsvRow(
            String recordType,
            String requestId,
            String endpoint,
            String round,
            String provider,
            String model,
            long inputTokens,
            long outputTokens,
            long totalTokens,
            BigDecimal inputCostUsd,
            BigDecimal outputCostUsd,
            BigDecimal totalCostUsd) {
        if (!StringUtils.hasText(csvPath)) {
            return;
        }
        String row = new StringBuilder()
                .append(csvEscape(Instant.now().toString())).append(',')
                .append(csvEscape(recordType)).append(',')
                .append(csvEscape(requestId)).append(',')
                .append(csvEscape(endpoint)).append(',')
                .append(csvEscape(round)).append(',')
                .append(csvEscape(provider)).append(',')
                .append(csvEscape(model)).append(',')
                .append(inputTokens).append(',')
                .append(outputTokens).append(',')
                .append(totalTokens).append(',')
                .append(inputCostUsd.toPlainString()).append(',')
                .append(outputCostUsd.toPlainString()).append(',')
                .append(totalCostUsd.toPlainString()).append('\n')
                .toString();

        synchronized (csvLock) {
            try {
                Path path = Paths.get(csvPath);
                Path parent = path.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                boolean writeHeader = !Files.exists(path) || Files.size(path) == 0L;
                if (writeHeader) {
                    Files.write(
                            path,
                            (CSV_HEADER + row).getBytes(StandardCharsets.UTF_8),
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                } else {
                    Files.write(
                            path,
                            row.getBytes(StandardCharsets.UTF_8),
                            StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                }
            } catch (IOException ex) {
                log.warn("[CostTracker] Failed to write CSV row to '{}': {}", csvPath, ex.getMessage());
            }
        }
    }

    private String csvEscape(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') >= 0 || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private ModelRate resolveRate(String model) {
        if (model != null && models != null) {
            String normalized = model.trim().toLowerCase(Locale.ROOT);
            for (Map.Entry<String, ModelRate> entry : models.entrySet()) {
                if (entry.getKey() != null && entry.getKey().trim().toLowerCase(Locale.ROOT).equals(normalized)) {
                    return entry.getValue();
                }
            }
        }
        ModelRate fallback = new ModelRate();
        fallback.setInputPerMillion(defaultInputPerMillion);
        fallback.setOutputPerMillion(defaultOutputPerMillion);
        return fallback;
    }

    public String getCsvPath() {
        return csvPath;
    }

    public void setCsvPath(String csvPath) {
        this.csvPath = csvPath;
    }

    public BigDecimal getDefaultInputPerMillion() {
        return defaultInputPerMillion;
    }

    public void setDefaultInputPerMillion(BigDecimal defaultInputPerMillion) {
        if (defaultInputPerMillion != null) {
            this.defaultInputPerMillion = defaultInputPerMillion;
        }
    }

    public BigDecimal getDefaultOutputPerMillion() {
        return defaultOutputPerMillion;
    }

    public void setDefaultOutputPerMillion(BigDecimal defaultOutputPerMillion) {
        if (defaultOutputPerMillion != null) {
            this.defaultOutputPerMillion = defaultOutputPerMillion;
        }
    }

    public Map<String, ModelRate> getModels() {
        return models;
    }

    public void setModels(Map<String, ModelRate> models) {
        this.models = models != null ? models : new HashMap<String, ModelRate>();
    }

    /**
     * Mutable per-request accumulator that records each individual API call
     * and finalizes an immutable RequestCostSummary.
     */
    public final class RequestTracker {

        private final String requestId;
        private final String endpoint;
        private final List<ApiCallCostRecord> apiCalls = new ArrayList<ApiCallCostRecord>();

        private RequestTracker(String requestId, String endpoint) {
            this.requestId = requestId;
            this.endpoint = endpoint;
        }

        public ApiCallCostRecord recordApiCall(
                String provider,
                String model,
                int round,
                long inputTokens,
                long outputTokens) {
            ApiCallCostRecord record = calculateCallCost(provider, model, round, inputTokens, outputTokens);
            apiCalls.add(record);
            log.info("[CostTracker][req={}][call={}][{} {}] inputTokens={}, outputTokens={}, totalTokens={}, costUsd=${}",
                    requestId, round, provider, model,
                    record.getInputTokens(), record.getOutputTokens(), record.getTotalTokens(),
                    record.getTotalCostUsd().toPlainString());
            appendCsvRow(
                    "API_CALL",
                    requestId,
                    endpoint,
                    String.valueOf(round),
                    provider,
                    model,
                    record.getInputTokens(),
                    record.getOutputTokens(),
                    record.getTotalTokens(),
                    record.getInputCostUsd(),
                    record.getOutputCostUsd(),
                    record.getTotalCostUsd());
            return record;
        }

        public RequestCostSummary finish() {
            long sumInput = 0L;
            long sumOutput = 0L;
            BigDecimal sumInputCost = BigDecimal.ZERO.setScale(COST_SCALE, RoundingMode.HALF_UP);
            BigDecimal sumOutputCost = BigDecimal.ZERO.setScale(COST_SCALE, RoundingMode.HALF_UP);
            BigDecimal sumCost = BigDecimal.ZERO.setScale(COST_SCALE, RoundingMode.HALF_UP);
            String lastProvider = "";
            String lastModel = "";
            for (ApiCallCostRecord call : apiCalls) {
                sumInput += call.getInputTokens();
                sumOutput += call.getOutputTokens();
                sumInputCost = sumInputCost.add(call.getInputCostUsd()).setScale(COST_SCALE, RoundingMode.HALF_UP);
                sumOutputCost = sumOutputCost.add(call.getOutputCostUsd()).setScale(COST_SCALE, RoundingMode.HALF_UP);
                sumCost = sumCost.add(call.getTotalCostUsd()).setScale(COST_SCALE, RoundingMode.HALF_UP);
                lastProvider = call.getProvider();
                lastModel = call.getModel();
            }
            RequestCostSummary summary = new RequestCostSummary(
                    requestId,
                    endpoint,
                    sumInput,
                    sumOutput,
                    sumInput + sumOutput,
                    sumCost,
                    apiCalls);
            recordCompletedRequest(summary);
            log.info("[CostTracker][req={}][{}] Request complete | apiCalls={}, totalInputTokens={}, totalOutputTokens={}, totalTokens={}, totalCostUsd=${}",
                    requestId, endpoint, apiCalls.size(),
                    summary.getTotalInputTokens(), summary.getTotalOutputTokens(), summary.getTotalTokens(),
                    summary.getTotalCostUsd().toPlainString());
            appendCsvRow(
                    "REQUEST_TOTAL",
                    requestId,
                    endpoint,
                    String.valueOf(apiCalls.size()),
                    lastProvider,
                    lastModel,
                    summary.getTotalInputTokens(),
                    summary.getTotalOutputTokens(),
                    summary.getTotalTokens(),
                    sumInputCost,
                    sumOutputCost,
                    summary.getTotalCostUsd());
            return summary;
        }
    }

    public static class ModelRate {

        private BigDecimal inputPerMillion = new BigDecimal("1.00");
        private BigDecimal outputPerMillion = new BigDecimal("3.00");

        public BigDecimal getInputPerMillion() {
            return inputPerMillion;
        }

        public void setInputPerMillion(BigDecimal inputPerMillion) {
            if (inputPerMillion != null) {
                this.inputPerMillion = inputPerMillion;
            }
        }

        public BigDecimal getOutputPerMillion() {
            return outputPerMillion;
        }

        public void setOutputPerMillion(BigDecimal outputPerMillion) {
            if (outputPerMillion != null) {
                this.outputPerMillion = outputPerMillion;
            }
        }
    }

    public static final class ApiCallCostRecord {

        private final String provider;
        private final String model;
        private final int round;
        private final long inputTokens;
        private final long outputTokens;
        private final long totalTokens;
        private final BigDecimal inputCostUsd;
        private final BigDecimal outputCostUsd;
        private final BigDecimal totalCostUsd;

        public ApiCallCostRecord(
                String provider,
                String model,
                int round,
                long inputTokens,
                long outputTokens,
                long totalTokens,
                BigDecimal inputCostUsd,
                BigDecimal outputCostUsd,
                BigDecimal totalCostUsd) {
            this.provider = provider;
            this.model = model;
            this.round = round;
            this.inputTokens = inputTokens;
            this.outputTokens = outputTokens;
            this.totalTokens = totalTokens;
            this.inputCostUsd = inputCostUsd;
            this.outputCostUsd = outputCostUsd;
            this.totalCostUsd = totalCostUsd;
        }

        public String getProvider() {
            return provider;
        }

        public String getModel() {
            return model;
        }

        public int getRound() {
            return round;
        }

        public long getInputTokens() {
            return inputTokens;
        }

        public long getOutputTokens() {
            return outputTokens;
        }

        public long getTotalTokens() {
            return totalTokens;
        }

        public BigDecimal getInputCostUsd() {
            return inputCostUsd;
        }

        public BigDecimal getOutputCostUsd() {
            return outputCostUsd;
        }

        public BigDecimal getTotalCostUsd() {
            return totalCostUsd;
        }
    }

    public static final class RequestCostSummary {

        private final String requestId;
        private final String endpoint;
        private final long totalInputTokens;
        private final long totalOutputTokens;
        private final long totalTokens;
        private final BigDecimal totalCostUsd;
        private final List<ApiCallCostRecord> apiCalls;

        public RequestCostSummary(
                String requestId,
                String endpoint,
                long totalInputTokens,
                long totalOutputTokens,
                long totalTokens,
                BigDecimal totalCostUsd,
                List<ApiCallCostRecord> apiCalls) {
            this.requestId = requestId;
            this.endpoint = endpoint;
            this.totalInputTokens = totalInputTokens;
            this.totalOutputTokens = totalOutputTokens;
            this.totalTokens = totalTokens;
            this.totalCostUsd = totalCostUsd;
            this.apiCalls = Collections.unmodifiableList(new ArrayList<ApiCallCostRecord>(apiCalls));
        }

        public String getRequestId() {
            return requestId;
        }

        public String getEndpoint() {
            return endpoint;
        }

        public long getTotalInputTokens() {
            return totalInputTokens;
        }

        public long getTotalOutputTokens() {
            return totalOutputTokens;
        }

        public long getTotalTokens() {
            return totalTokens;
        }

        public BigDecimal getTotalCostUsd() {
            return totalCostUsd;
        }

        public List<ApiCallCostRecord> getApiCalls() {
            return apiCalls;
        }
    }

    public static final class SessionCostSnapshot {

        private final long totalRequests;
        private final long totalApiCalls;
        private final long totalInputTokens;
        private final long totalOutputTokens;
        private final long totalTokens;
        private final BigDecimal totalCostUsd;
        private final List<RequestCostSummary> recentRequests;

        public SessionCostSnapshot(
                long totalRequests,
                long totalApiCalls,
                long totalInputTokens,
                long totalOutputTokens,
                long totalTokens,
                BigDecimal totalCostUsd,
                List<RequestCostSummary> recentRequests) {
            this.totalRequests = totalRequests;
            this.totalApiCalls = totalApiCalls;
            this.totalInputTokens = totalInputTokens;
            this.totalOutputTokens = totalOutputTokens;
            this.totalTokens = totalTokens;
            this.totalCostUsd = totalCostUsd;
            this.recentRequests = Collections.unmodifiableList(new ArrayList<RequestCostSummary>(recentRequests));
        }

        public long getTotalRequests() {
            return totalRequests;
        }

        public long getTotalApiCalls() {
            return totalApiCalls;
        }

        public long getTotalInputTokens() {
            return totalInputTokens;
        }

        public long getTotalOutputTokens() {
            return totalOutputTokens;
        }

        public long getTotalTokens() {
            return totalTokens;
        }

        public BigDecimal getTotalCostUsd() {
            return totalCostUsd;
        }

        public List<RequestCostSummary> getRecentRequests() {
            return recentRequests;
        }
    }
}

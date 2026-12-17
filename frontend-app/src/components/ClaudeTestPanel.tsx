"use client";

import { useState } from "react";
import styles from "../app/page.module.css";

interface ToolExecutionTrace {
  toolName: string;
  output: string;
  error: boolean;
}

interface ClaudeApiResponse {
  text?: string;
  model?: string;
  toolCalls?: ToolExecutionTrace[];
  error?: string;
}

type ClaudeEndpoint = "/api/claude/ask" | "/api/claude/tools/ask";

const DEFAULT_PROMPT =
  "Write hello tool test to target/tool-test.txt, read it back, and run ToolsTest.";

/**
 * Accepts either a raw JSON object string (e.g. {"prompt":"..."}) or plain text
 * and converts it into the JSON body expected by the Spring Boot REST endpoints.
 */
function buildRequestBody(rawInput: string): Record<string, unknown> {
  const trimmed = rawInput.trim();
  if (!trimmed) {
    return {};
  }
  if (trimmed.startsWith("{")) {
    const parsed: unknown = JSON.parse(trimmed);
    if (typeof parsed !== "object" || parsed === null || Array.isArray(parsed)) {
      throw new Error("JSON request body must be a JSON object.");
    }
    return parsed as Record<string, unknown>;
  }
  return { prompt: trimmed };
}

export default function ClaudeTestPanel() {
  const [requestInput, setRequestInput] = useState(DEFAULT_PROMPT);
  const [responseText, setResponseText] = useState<string | null>(null);
  const [modelName, setModelName] = useState<string | null>(null);
  const [toolCalls, setToolCalls] = useState<ToolExecutionTrace[]>([]);
  const [errorText, setErrorText] = useState<string | null>(null);
  const [activeEndpoint, setActiveEndpoint] = useState<ClaudeEndpoint | null>(
    null
  );

  const isLoading = activeEndpoint !== null;

  async function invokeClaudeEndpoint(endpoint: ClaudeEndpoint) {
    setErrorText(null);

    let payload: Record<string, unknown>;
    try {
      payload = buildRequestBody(requestInput);
    } catch (err) {
      setResponseText(null);
      setModelName(null);
      setToolCalls([]);
      setErrorText(
        err instanceof Error
          ? `Invalid JSON body: ${err.message}`
          : "Invalid request body."
      );
      return;
    }

    setActiveEndpoint(endpoint);

    try {
      const res = await fetch(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
        },
        body: JSON.stringify(payload),
      });

      const rawBody = await res.text();
      let data: ClaudeApiResponse = {};
      if (rawBody) {
        try {
          data = JSON.parse(rawBody) as ClaudeApiResponse;
        } catch {
          data = { error: rawBody };
        }
      }

      if (!res.ok || data.error) {
        setResponseText(null);
        setModelName(null);
        setToolCalls([]);
        setErrorText(
          data.error ?? `Request failed with status ${res.status}.`
        );
        return;
      }

      setResponseText(data.text ?? "No text returned from Claude API.");
      setModelName(data.model ?? null);
      setToolCalls(Array.isArray(data.toolCalls) ? data.toolCalls : []);
    } catch {
      setResponseText(null);
      setModelName(null);
      setToolCalls([]);
      setErrorText(
        'Unable to reach backend service on port 8080. Start backend-app with "mvn spring-boot:run".'
      );
    } finally {
      setActiveEndpoint(null);
    }
  }

  return (
    <section
      className={styles.claudeSection}
      aria-labelledby="claude-copilot-heading"
    >
      <div className={styles.claudeHeader}>
        <h2 id="claude-copilot-heading" className={styles.claudeHeading}>
          AI Co-Pilot &amp; Tool Testing
        </h2>
      </div>

      <div className={styles.inputGroup}>
        <label htmlFor="claude-prompt-input" className={styles.inputLabel}>
          Request Body (prompt text or JSON object like{" "}
          <code>{`{"prompt":"..."}`}</code>)
        </label>
        <textarea
          id="claude-prompt-input"
          className={styles.promptInput}
          rows={3}
          value={requestInput}
          onChange={(e) => setRequestInput(e.target.value)}
          placeholder='Enter a prompt or JSON body e.g. {"prompt":"What is an AI agent?"}'
          disabled={isLoading}
        />
      </div>

      <div className={styles.claudeActions}>
        <button
          id="claude-api-btn"
          type="button"
          className={styles.claudeBtn}
          onClick={() => invokeClaudeEndpoint("/api/claude/ask")}
          disabled={isLoading}
          aria-busy={activeEndpoint === "/api/claude/ask"}
        >
          {activeEndpoint === "/api/claude/ask" ? (
            <>
              <span className={styles.spinner} aria-hidden="true" />
              Calling Claude...
            </>
          ) : (
            "Ask Claude AI"
          )}
        </button>

        <button
          id="claude-tools-btn"
          type="button"
          className={styles.claudeToolsBtn}
          onClick={() => invokeClaudeEndpoint("/api/claude/tools/ask")}
          disabled={isLoading}
          aria-busy={activeEndpoint === "/api/claude/tools/ask"}
        >
          {activeEndpoint === "/api/claude/tools/ask" ? (
            <>
              <span className={styles.spinner} aria-hidden="true" />
              Running Tools...
            </>
          ) : (
            "Run With Tools"
          )}
        </button>
      </div>

      {(responseText || errorText) && (
        <div
          id="claude-api-response"
          role="status"
          aria-live="polite"
          className={
            errorText
              ? `${styles.responseBox} ${styles.responseError}`
              : styles.responseBox
          }
        >
          <div className={styles.responseMeta}>
            <span className={styles.responseBadge}>
              {errorText ? "Backend Error" : "Claude Response"}
            </span>
            {modelName && !errorText && (
              <span className={styles.modelTag}>{modelName}</span>
            )}
          </div>
          <p className={styles.responseText}>{errorText ?? responseText}</p>

          {toolCalls.length > 0 && !errorText && (
            <div className={styles.toolCallsWrapper}>
              <h3 className={styles.toolCallsTitle}>
                Executed Tools ({toolCalls.length})
              </h3>
              <ul className={styles.toolCallsList}>
                {toolCalls.map((call, idx) => (
                  <li
                    key={`${call.toolName}-${idx}`}
                    className={styles.toolCallItem}
                  >
                    <div className={styles.toolCallHeader}>
                      <span className={styles.toolCallName}>
                        {call.toolName}
                      </span>
                      <span
                        className={
                          call.error
                            ? `${styles.toolStatus} ${styles.toolStatusError}`
                            : styles.toolStatus
                        }
                      >
                        {call.error ? "Error" : "OK"}
                      </span>
                    </div>
                    <pre className={styles.toolCallOutput}>{call.output}</pre>
                  </li>
                ))}
              </ul>
            </div>
          )}
        </div>
      )}
    </section>
  );
}

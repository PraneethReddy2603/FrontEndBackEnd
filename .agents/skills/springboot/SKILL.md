---
name: springboot
description: >-
  Use this skill when building or modifying Spring Boot backend services in Java,
  including Maven dependency management, reading configuration from application.properties,
  integrating the Anthropic Claude Java SDK, and exposing REST endpoints.
---

# Spring Boot Backend Skill

Follow these guidelines when creating or updating Spring Boot backend services:

## Technology Stack
1. **Build Tool**: Use Apache Maven (`pom.xml`) with `spring-boot-starter-parent` (use `2.7.18` when targeting Java 8, or `3.x` when targeting Java 17+).
2. **Web Layer**: Use `spring-boot-starter-web` with `@RestController`, `@RequestMapping`, and explicit `@CrossOrigin` configuration for frontend origins (e.g., `http://localhost:3000`).
3. **Anthropic Claude SDK**: Add the official Anthropic Java SDK Maven dependency:
   ```xml
   <dependency>
       <groupId>com.anthropic</groupId>
       <artifactId>anthropic-java</artifactId>
       <version>3.24.0</version>
   </dependency>
   ```

## Configuration & Security
1. **Properties-Driven Config**: Store `anthropic.api.key`, `anthropic.model`, and `app.cors.allowed-origins` in `src/main/resources/application.properties` (supporting environment variable overrides like `${ANTHROPIC_API_KEY:}`).
2. **Never Hardcode Secrets**: Always inject the API key via `@Value("${anthropic.api.key:}")` or `@ConfigurationProperties` and fail fast with a clear error message if the key is empty.

## Claude API Invocation Pattern
1. Isolate Claude API calls in a dedicated `@Service` class (e.g., `ClaudeApiService`).
2. Initialize `AnthropicClient` using `AnthropicOkHttpClient.builder().apiKey(apiKey).build()`.
3. Build `MessageCreateParams` with `.model(model)`, `.maxTokens(...)`, and `.addUserMessage(prompt)`, invoke `client.messages().create(params)`, and extract the text blocks from `message.content()`.
4. Expose a clean JSON REST endpoint (e.g., `POST /api/claude/ask`) that returns structured response payloads and handles upstream or configuration errors gracefully.

## Running Locally
Run from the backend project root (containing `pom.xml`):
```powershell
mvn spring-boot:run
```


package vn.rikkei.helpdesk.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.helpdesk.common.BusinessException;

/**
 * Khách hàng HTTP gọi API Chat Completions kiểu OpenAI.
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);
    private static final long MAX_RETRY_AFTER_MS = 3000L;
    private static final long DEFAULT_RETRY_AFTER_MS = 1000L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String endpointUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;

    public LlmClient(
            ObjectMapper objectMapper,
            @Value("${llm.base-url}") String baseUrl,
            @Value("${llm.api-key:}") String apiKey,
            @Value("${llm.model}") String model,
            @Value("${llm.timeout-seconds:20}") int timeoutSeconds) {
        this.objectMapper = objectMapper;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(this.timeoutSeconds))
                .build();
        String trimmedBase = baseUrl == null ? "" : baseUrl.trim();
        while (trimmedBase.endsWith("/")) {
            trimmedBase = trimmedBase.substring(0, trimmedBase.length() - 1);
        }
        this.endpointUrl = trimmedBase + "/chat/completions";
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model == null ? "" : model.trim();
    }

    public String getModel() {
        return model;
    }

    /**
     * Gửi tin nhắn system + user tới LLM và trả về choices[0].message.content.
     */
    public String chat(String systemPrompt, String userPrompt) {
        String requestBody = serializeRequest(systemPrompt, userPrompt);
        HttpResponse<String> response = sendWithRateLimitRetry(requestBody);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            log.warn("LLM trả mã HTTP {}", response.statusCode());
            throw unavailable();
        }
        return extractAssistantContent(response.body());
    }

    private HttpResponse<String> sendWithRateLimitRetry(String requestBody) {
        HttpResponse<String> response = sendOnce(requestBody);
        if (response.statusCode() == 429) {
            long waitMs = parseRetryAfterMs(response.headers().firstValue("Retry-After"));
            sleepQuietly(waitMs);
            response = sendOnce(requestBody);
        }
        return response;
    }

    private HttpResponse<String> sendOnce(String requestBody) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(endpointUrl))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException | IllegalArgumentException ex) {
            log.warn("Không gọi được LLM ({})", ex.getClass().getSimpleName());
            throw unavailable();
        }
    }

    private String serializeRequest(String systemPrompt, String userPrompt) {
        try {
            Map<String, Object> payload = Map.of(
                    "model", model,
                    "temperature", 0.2,
                    "response_format", Map.of("type", "json_object"),
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userPrompt)));
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw unavailable();
        }
    }

    private String extractAssistantContent(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw new BadLlmOutputException("Phản hồi LLM rỗng");
        }
        try {
            JsonNode root = objectMapper.readTree(rawBody);
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new BadLlmOutputException("LLM không trả về choices");
            }
            JsonNode content = choices.get(0).path("message").path("content");
            if (!content.isTextual() || content.asText().isBlank()) {
                throw new BadLlmOutputException("LLM trả về content rỗng");
            }
            return content.asText();
        } catch (JsonProcessingException ex) {
            throw new BadLlmOutputException("Phản hồi HTTP từ LLM không phải JSON hợp lệ");
        }
    }

    private long parseRetryAfterMs(Optional<String> headerValue) {
        if (headerValue.isEmpty() || headerValue.get().isBlank()) {
            return DEFAULT_RETRY_AFTER_MS;
        }
        String raw = headerValue.get().trim();
        try {
            long seconds = Long.parseLong(raw);
            return clampWaitMs(seconds * 1000L);
        } catch (NumberFormatException ignored) {
            // Thử định dạng HTTP-date theo chuẩn RFC 1123
        }
        try {
            Instant retryAt = ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            long diffMs = Duration.between(Instant.now(), retryAt).toMillis();
            return clampWaitMs(diffMs);
        } catch (DateTimeParseException ignored) {
            return DEFAULT_RETRY_AFTER_MS;
        }
    }

    private long clampWaitMs(long ms) {
        if (ms < 0) {
            return 0L;
        }
        return Math.min(ms, MAX_RETRY_AFTER_MS);
    }

    private void sleepQuietly(long waitMs) {
        if (waitMs <= 0) {
            return;
        }
        try {
            Thread.sleep(waitMs);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
    }

    private BusinessException unavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "AI_UNAVAILABLE",
                "Dịch vụ AI tạm thời không khả dụng");
    }

    static class BadLlmOutputException extends RuntimeException {
        BadLlmOutputException(String message) {
            super(message);
        }
    }
}

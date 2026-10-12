package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Suite.JudgeConfig;
import com.fasterxml.jackson.databind.JsonNode;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** LLM judge backed by the Anthropic Messages API (plain HTTP, no SDK dependency). */
public final class AnthropicJudge implements Judge {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String apiKey;
    private final String model;
    private final int maxTokens;
    private final URI endpoint;

    public AnthropicJudge(String apiKey, String model, int maxTokens, String baseUrl) {
        if (apiKey == null || apiKey.isBlank()) throw new IllegalArgumentException("judge API key is not set");
        this.apiKey = apiKey;
        this.model = model;
        this.maxTokens = maxTokens;
        String base = baseUrl == null ? "https://api.anthropic.com" : baseUrl.replaceAll("/+$", "");
        this.endpoint = URI.create(base + "/v1/messages");
    }

    public static Judge from(JudgeConfig cfg) {
        if (!"anthropic".equals(cfg.provider()))
            throw new IllegalArgumentException("unsupported judge.provider '" + cfg.provider() + "' (anthropic)");
        return new AnthropicJudge(System.getenv(cfg.apiKeyEnv()), cfg.model(), cfg.maxTokens(), cfg.baseUrl());
    }

    @Override
    public Verdict judge(String prompt) throws Exception {
        Map<String, Object> body = Map.of(
                "model", model,
                "max_tokens", maxTokens,
                "temperature", 0,
                "messages", List.of(Map.of("role", "user", "content", prompt)));
        HttpRequest req = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(120))
                .header("content-type", "application/json")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .POST(HttpRequest.BodyPublishers.ofString(Json.MAPPER.writeValueAsString(body)))
                .build();

        HttpResponse<String> resp = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            int sc = resp.statusCode();
            if (sc != 429 && sc < 500) break;
            Thread.sleep(1000L * attempt * attempt);
        }
        if (resp.statusCode() / 100 != 2)
            throw new IllegalStateException("Anthropic API HTTP " + resp.statusCode() + ": " + resp.body());
        JsonNode root = Json.MAPPER.readTree(resp.body());
        StringBuilder text = new StringBuilder();
        for (JsonNode block : root.path("content")) {
            if ("text".equals(block.path("type").asText())) text.append(block.path("text").asText());
        }
        return LlmJudgeGrader.parseVerdict(text.toString());
    }
}

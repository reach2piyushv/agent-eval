package ai.everywhere.agenteval.adapter;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Suite.AgentConfig;
import ai.everywhere.agenteval.model.Trace;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Deterministic API checks (e.g. an MCP gateway's auth, RBAC, rate limits). The case input is
 * {@code {method, path, headers, body}}; the trace output is the response body and
 * {@code metadata.status}/{@code metadata.headers} hold the response status and headers.
 * Non-2xx statuses are NOT errors here: asserting on them is the point.
 */
public final class HttpProbeAdapter implements AgentAdapter {
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final String baseUrl;
    private final Map<String, String> defaultHeaders;
    private final Duration timeout;

    public HttpProbeAdapter(String baseUrl, Map<String, String> defaultHeaders, long timeoutMs) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.defaultHeaders = defaultHeaders == null ? Map.of() : defaultHeaders;
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    public static HttpProbeAdapter from(AgentConfig cfg) {
        return new HttpProbeAdapter(cfg.baseUrl(), cfg.headers(), cfg.timeout());
    }

    @Override
    @SuppressWarnings("unchecked")
    public Trace run(AgentRequest request) throws Exception {
        if (!(request.input() instanceof Map<?, ?> in))
            throw new IllegalArgumentException("http_probe input must be a map {method, path, headers, body}");
        String method = String.valueOf(((Map<String, Object>) in).getOrDefault("method", "GET")).toUpperCase();
        String path = String.valueOf(((Map<String, Object>) in).getOrDefault("path", "/"));
        Object body = in.get("body");
        String bodyText = body == null ? null : (body instanceof String s ? s : Json.write(body));

        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(timeout);
        Map<String, String> hs = new LinkedHashMap<>(defaultHeaders);
        if (in.get("headers") instanceof Map<?, ?> h) h.forEach((k, v) -> hs.put(String.valueOf(k), String.valueOf(v)));
        if (bodyText != null) hs.putIfAbsent("Content-Type", "application/json");
        hs.forEach(b::header);
        b.method(method, bodyText == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(bodyText));

        HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        Map<String, Object> respHeaders = new LinkedHashMap<>();
        resp.headers().map().forEach((k, v) -> respHeaders.put(k.toLowerCase(), String.join(",", v)));
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("status", resp.statusCode());
        meta.put("headers", respHeaders);
        return new Trace(resp.body(), null, null, null, null, meta);
    }

    @Override
    public String describe() {
        return "http_probe: " + baseUrl;
    }
}

package ai.everywhere.agenteval.adapter;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Suite.AgentConfig;
import ai.everywhere.agenteval.model.Trace;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** POSTs the request JSON to an agent endpoint; the response body is the trace (SPEC §5.3). */
public final class HttpAdapter implements AgentAdapter {
    private final HttpClient client;
    private final URI url;
    private final Map<String, String> headers;
    private final Duration timeout;

    public HttpAdapter(String url, Map<String, String> headers, long timeoutMs) {
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
        this.url = URI.create(url);
        this.headers = headers == null ? Map.of() : headers;
        this.timeout = Duration.ofMillis(timeoutMs);
    }

    public static HttpAdapter from(AgentConfig cfg) {
        return new HttpAdapter(cfg.url(), cfg.headers(), cfg.timeout());
    }

    @Override
    public Trace run(AgentRequest request) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(url)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(request)));
        headers.forEach(b::header);
        HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        Trace trace = TraceParser.parse(resp.body());
        if (resp.statusCode() / 100 != 2) {
            return trace.withError("HTTP " + resp.statusCode());
        }
        return trace;
    }

    @Override
    public String describe() {
        return "http: " + url;
    }
}

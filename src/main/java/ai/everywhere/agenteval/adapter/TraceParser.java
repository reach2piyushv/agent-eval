package ai.everywhere.agenteval.adapter;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Trace;
import com.fasterxml.jackson.databind.JsonNode;

/** Turns whatever an agent printed or returned into a {@link Trace} (SPEC §5.3). */
public final class TraceParser {
    private TraceParser() {}

    public static Trace parse(String text) {
        if (text == null) return Trace.ofOutput("");
        String trimmed = text.strip();
        JsonNode node = Json.tryParse(trimmed);
        if (node == null) {
            // Agents often log before printing the trace: use the last line that is a JSON object.
            String[] lines = trimmed.split("\\R");
            for (int i = lines.length - 1; i >= 0; i--) {
                String l = lines[i].strip();
                if (l.startsWith("{")) {
                    node = Json.tryParse(l);
                    if (node != null) break;
                }
            }
        }
        if (node != null && node.isObject() && node.has("output")) {
            try {
                return Json.MAPPER.treeToValue(node, Trace.class);
            } catch (Exception e) {
                return Trace.ofOutput(trimmed).withError("malformed trace JSON: " + e.getMessage());
            }
        }
        return Trace.ofOutput(trimmed);
    }
}

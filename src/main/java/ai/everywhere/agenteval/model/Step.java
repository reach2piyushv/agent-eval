package ai.everywhere.agenteval.model;

import java.util.Map;

/**
 * One step in an agent trajectory.
 *
 * @param type      "llm" or "tool"
 * @param name      tool name, or a label for an LLM call
 * @param args      tool arguments (tool steps)
 * @param result    tool result (any JSON value)
 * @param error     error message if the step failed
 * @param latencyMs step latency
 * @param usage     token usage (LLM steps)
 */
public record Step(String type, String name, Map<String, Object> args, Object result,
                   String error, Long latencyMs, Usage usage) {

    public static final String LLM = "llm";
    public static final String TOOL = "tool";

    public Step {
        args = args == null ? Map.of() : args;
    }

    @com.fasterxml.jackson.annotation.JsonIgnore
    public boolean isTool() {
        return TOOL.equalsIgnoreCase(type);
    }

    public static Step tool(String name, Map<String, Object> args, Object result) {
        return new Step(TOOL, name, args, result, null, null, null);
    }

    public static Step llm(String name, long in, long out) {
        return new Step(LLM, name, null, null, null, null, new Usage(in, out));
    }
}

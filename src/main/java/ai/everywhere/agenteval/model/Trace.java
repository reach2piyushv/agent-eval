package ai.everywhere.agenteval.model;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.List;
import java.util.Map;

/** Everything an agent did during one trial. Only {@code output} is required (see SPEC §5.2). */
public record Trace(String output, List<Step> steps, Usage usage, Long latencyMs,
                    String error, Map<String, Object> metadata) {

    public Trace {
        output = output == null ? "" : output;
        steps = steps == null ? List.of() : List.copyOf(steps);
        metadata = metadata == null ? Map.of() : metadata;
    }

    public static Trace ofOutput(String output) {
        return new Trace(output, null, null, null, null, null);
    }

    public static Trace ofError(String error, Long latencyMs) {
        return new Trace("", null, null, latencyMs, error, null);
    }

    @JsonIgnore
    public List<Step> toolCalls() {
        return steps.stream().filter(Step::isTool).toList();
    }

    /** Declared usage, or the sum of step usages when not declared. */
    @JsonIgnore
    public Usage totalUsage() {
        if (usage != null) return usage;
        Usage sum = Usage.ZERO;
        for (Step s : steps) sum = sum.plus(s.usage());
        return sum;
    }

    public Trace withLatency(long ms) {
        return new Trace(output, steps, usage, ms, error, metadata);
    }

    public Trace withError(String err) {
        return new Trace(output, steps, usage, latencyMs, err, metadata);
    }
}

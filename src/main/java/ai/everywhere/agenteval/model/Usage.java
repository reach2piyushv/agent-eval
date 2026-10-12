package ai.everywhere.agenteval.model;

/** Token usage for one step or a whole trace. */
public record Usage(long inputTokens, long outputTokens) {
    public static final Usage ZERO = new Usage(0, 0);

    public long total() {
        return inputTokens + outputTokens;
    }

    public Usage plus(Usage other) {
        if (other == null) return this;
        return new Usage(inputTokens + other.inputTokens, outputTokens + other.outputTokens);
    }
}

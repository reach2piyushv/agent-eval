package ai.everywhere.agenteval.adapter;

import ai.everywhere.agenteval.model.Trace;

/**
 * The only thing Agent Eval needs from an agent: given a request, return a trace.
 * Implementations must be thread-safe; the runner calls {@link #run} concurrently.
 */
@FunctionalInterface
public interface AgentAdapter {

    Trace run(AgentRequest request) throws Exception;

    /** Short human description used in reports. */
    default String describe() {
        return getClass().getSimpleName();
    }

    /** Request sent to the agent (SPEC §5.1). */
    record AgentRequest(String caseId, int trial, Object input) {
        /** The input as plain text, for agents that only take a prompt. */
        public String inputText() {
            return input instanceof String s ? s : ai.everywhere.agenteval.Json.write(input);
        }
    }
}

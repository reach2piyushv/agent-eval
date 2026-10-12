package ai.everywhere.agenteval.adapter;

import ai.everywhere.agenteval.model.Suite;

import java.io.File;

/** Builds the adapter declared in a suite's {@code agent} block. */
public final class Adapters {
    private Adapters() {}

    public static AgentAdapter fromSuite(Suite suite, File suiteDir) {
        Suite.AgentConfig cfg = suite.agent();
        if (cfg == null) throw new IllegalArgumentException("suite has no 'agent' block");
        return switch (cfg.type()) {
            case "command" -> CommandAdapter.from(cfg, suiteDir);
            case "http" -> HttpAdapter.from(cfg);
            case "http_probe" -> HttpProbeAdapter.from(cfg);
            default -> throw new IllegalArgumentException("unknown agent.type: " + cfg.type());
        };
    }
}

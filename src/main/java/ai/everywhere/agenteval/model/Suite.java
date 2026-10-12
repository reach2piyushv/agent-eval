package ai.everywhere.agenteval.model;

import java.util.List;
import java.util.Map;

/** A suite file (SPEC §4). */
public record Suite(
        String name,
        String description,
        AgentConfig agent,
        Defaults defaults,
        JudgeConfig judge,
        Pricing pricing,
        Gates gates,
        List<TestCase> cases) {

    public Suite {
        defaults = defaults == null ? Defaults.DEFAULT : defaults;
        gates = gates == null ? Gates.DEFAULT : gates;
        cases = cases == null ? List.of() : List.copyOf(cases);
    }

    public Suite withCases(List<TestCase> newCases) {
        return new Suite(name, description, agent, defaults, judge, pricing, gates, newCases);
    }

    public Suite withDefaults(Defaults d) {
        return new Suite(name, description, agent, d, judge, pricing, gates, cases);
    }

    public int trialsFor(TestCase c) {
        return c.trials() != null ? c.trials() : defaults.trials();
    }

    public double thresholdFor(TestCase c) {
        return c.passThreshold() != null ? c.passThreshold() : defaults.passThreshold();
    }

    /** How to reach the agent under test. Fields used depend on {@code type}. */
    public record AgentConfig(String type, List<String> command, String workingDir,
                              Map<String, String> env, String url, String baseUrl,
                              Map<String, String> headers, Long timeoutMs) {
        public long timeout() {
            return timeoutMs == null ? 60_000 : timeoutMs;
        }
    }

    public record Defaults(Integer trials, Double passThreshold, Integer concurrency) {
        public static final Defaults DEFAULT = new Defaults(1, 1.0, 4);

        public Defaults {
            trials = trials == null ? 1 : trials;
            passThreshold = passThreshold == null ? 1.0 : passThreshold;
            concurrency = concurrency == null ? 4 : concurrency;
            if (trials < 1) throw new IllegalArgumentException("defaults.trials must be >= 1");
            if (passThreshold < 0 || passThreshold > 1)
                throw new IllegalArgumentException("defaults.pass_threshold must be within 0..1");
        }
    }

    public record JudgeConfig(String provider, String model, String apiKeyEnv, String baseUrl, Integer maxTokens) {
        public JudgeConfig {
            provider = provider == null ? "anthropic" : provider;
            apiKeyEnv = apiKeyEnv == null ? "ANTHROPIC_API_KEY" : apiKeyEnv;
            maxTokens = maxTokens == null ? 512 : maxTokens;
        }
    }

    /** USD per million tokens. */
    public record Pricing(double inputPerMtok, double outputPerMtok) {
        public double cost(Usage u) {
            return (u.inputTokens() * inputPerMtok + u.outputTokens() * outputPerMtok) / 1_000_000.0;
        }
    }

    public record Gates(Double minScore, Double maxRegression) {
        public static final Gates DEFAULT = new Gates(null, null);

        public Gates {
            minScore = minScore == null ? 0.0 : minScore;
            maxRegression = maxRegression == null ? 0.0 : maxRegression;
        }
    }
}

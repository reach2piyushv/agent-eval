package ai.everywhere.agenteval.junit;

import ai.everywhere.agenteval.adapter.AgentAdapter;
import ai.everywhere.agenteval.grader.AnthropicJudge;
import ai.everywhere.agenteval.grader.GraderRegistry;
import ai.everywhere.agenteval.grader.Judge;
import ai.everywhere.agenteval.model.Results.RunReport;
import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.report.Reports;
import ai.everywhere.agenteval.runner.EvalRunner;
import ai.everywhere.agenteval.suite.SuiteLoader;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/**
 * Embedding / JUnit API. No test-framework dependency: failures throw {@link AssertionError},
 * which JUnit 5, JUnit 4 and TestNG all report as test failures.
 *
 * <pre>{@code
 * @Test
 * void weatherAgentMeetsTheBar() {
 *     AgentEval.suite(Path.of("evals/weather.yaml"))
 *              .agent(req -> myAgent.handle(req.inputText()))
 *              .reportTo(Path.of("target/agent-eval"))
 *              .assertGatePasses();
 * }
 * }</pre>
 */
public final class AgentEval {
    private Suite suite;
    private AgentAdapter adapter;
    private Judge judge;
    private GraderRegistry graders = new GraderRegistry();
    private Path reportDir;

    private AgentEval(Suite suite) {
        this.suite = suite;
    }

    /** Loads a suite; its {@code agent} block is optional because you supply the adapter in code. */
    public static AgentEval suite(Path yaml) {
        return new AgentEval(new SuiteLoader().loadProgrammatic(yaml));
    }

    public static AgentEval suite(Suite suite) {
        return new AgentEval(suite);
    }

    public AgentEval agent(AgentAdapter adapter) {
        this.adapter = adapter;
        return this;
    }

    public AgentEval judge(Judge judge) {
        this.judge = judge;
        return this;
    }

    public AgentEval graders(GraderRegistry graders) {
        this.graders = graders;
        return this;
    }

    public AgentEval reportTo(Path dir) {
        this.reportDir = dir;
        return this;
    }

    public AgentEval trials(int k) {
        Suite.Defaults d = suite.defaults();
        suite = suite.withDefaults(new Suite.Defaults(k, d.passThreshold(), d.concurrency()));
        return this;
    }

    public RunReport run() {
        if (adapter == null) throw new IllegalStateException("call .agent(...) first");
        Judge j = judge;
        if (j == null && suite.judge() != null && suite.judge().model() != null && !suite.judge().model().isBlank()) {
            boolean needs = suite.cases().stream().flatMap(c -> c.assertions().stream())
                    .anyMatch(a -> "llm_judge".equals(a.getType()));
            if (needs) j = AnthropicJudge.from(suite.judge());
        }
        RunReport r = new EvalRunner(graders, j, null).run(suite, adapter);
        if (reportDir != null) {
            try {
                Reports.write(r, reportDir);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return r;
    }

    /** Runs the suite and throws AssertionError with a readable summary if the gate fails. */
    public RunReport assertGatePasses() {
        RunReport r = run();
        if (!r.gate().passed()) throw new AssertionError("Agent eval gate failed:" + Reports.console(r));
        return r;
    }

    /** Runs the suite and throws AssertionError if the gate unexpectedly passes (for planted-bug tests). */
    public RunReport assertGateFails() {
        RunReport r = run();
        if (r.gate().passed()) throw new AssertionError("Expected the eval gate to fail but it passed:" + Reports.console(r));
        return r;
    }
}

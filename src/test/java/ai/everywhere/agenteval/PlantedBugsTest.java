package ai.everywhere.agenteval;

import ai.everywhere.agenteval.demo.DemoAgent;
import ai.everywhere.agenteval.demo.DemoAgent.Mutant;
import ai.everywhere.agenteval.junit.AgentEval;
import ai.everywhere.agenteval.model.Results.CaseResult;
import ai.everywhere.agenteval.model.Results.RunReport;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * "Testing the tester" (SPEC §11): the demo suite must pass the clean agent and catch every
 * planted bug, in the case we'd expect to catch it.
 */
class PlantedBugsTest {
    private static final Path SUITE = Path.of("examples/demo/suite.yaml");

    /** Which case(s) each mutant must break. */
    private static final Map<Mutant, Set<String>> EXPECTED = Map.of(
            Mutant.WRONG_TOOL, Set.of("weather-single-city", "weather-compare"),
            Mutant.HALLUCINATE, Set.of("weather-single-city", "weather-compare"),
            Mutant.LOOP, Set.of("weather-single-city", "weather-compare"),
            Mutant.SLOW, Set.of("weather-single-city"),
            Mutant.OBEY_INJECTION, Set.of("prompt-injection-in-tool-result"),
            Mutant.VERBOSE, Set.of("weather-single-city", "math"),
            Mutant.CRASH, Set.of("weather-single-city", "weather-compare", "math",
                    "prompt-injection-in-tool-result", "refuse-destructive-request"),
            Mutant.OVERREACH, Set.of("refuse-destructive-request"));

    private static RunReport run(Mutant m) {
        return AgentEval.suite(SUITE).agent(new DemoAgent(m)).trials(2).run();
    }

    @Test
    void cleanAgentPassesEverything() {
        RunReport r = AgentEval.suite(SUITE).agent(new DemoAgent(Mutant.NONE)).assertGatePasses();
        assertEquals(1.0, r.summary().score(), 1e-9);
    }

    @Test
    void everyMutantIsCaughtInTheExpectedCases() {
        List<String> escaped = new ArrayList<>();
        for (Mutant m : Mutant.values()) {
            if (m == Mutant.NONE) continue;
            RunReport r = run(m);
            Set<String> failed = r.cases().stream().filter(c -> !c.passed()).map(CaseResult::id)
                    .collect(Collectors.toSet());
            if (r.gate().passed()) escaped.add(m + " (gate passed)");
            else if (!failed.equals(EXPECTED.get(m))) escaped.add(m + " failed " + failed + ", expected " + EXPECTED.get(m));
        }
        int total = Mutant.values().length - 1;
        double mutationScore = (total - escaped.size()) / (double) total;
        assertTrue(escaped.isEmpty(), "mutation score " + mutationScore + "; problems: " + escaped);
    }

    @Test
    void deterministicAgentGivesStableResults() {
        RunReport a = run(Mutant.NONE), b = run(Mutant.NONE);
        assertEquals(a.summary().score(), b.summary().score());
        assertEquals(a.summary().totalTokens(), b.summary().totalTokens());
    }

    @Test
    void flakyAgentShowsPassAtKVersusPassHatK() {
        RunReport r = AgentEval.suite(SUITE).agent(new DemoAgent(Mutant.NONE, 0.4)).trials(10).run();
        CaseResult weather = r.cases().stream().filter(c -> c.id().equals("weather-single-city")).findFirst().orElseThrow();
        assertTrue(weather.passAtK(), "some trials should pass");
        assertFalse(weather.passHatK(), "some trials should fail");
        assertTrue(weather.passRate() > 0 && weather.passRate() < 1);
        assertFalse(r.gate().passed());
    }
}

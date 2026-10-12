package ai.everywhere.agenteval;

import ai.everywhere.agenteval.adapter.AgentAdapter;
import ai.everywhere.agenteval.adapter.TraceParser;
import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.CaseResult;
import ai.everywhere.agenteval.model.Results.Diff;
import ai.everywhere.agenteval.model.Results.RunReport;
import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.model.TestCase;
import ai.everywhere.agenteval.model.Trace;
import ai.everywhere.agenteval.runner.BaselineDiff;
import ai.everywhere.agenteval.runner.EvalRunner;
import ai.everywhere.agenteval.runner.Gates;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunnerTest {

    private static Suite suite(int trials, double threshold, Double minScore, TestCase... cases) {
        return new Suite("t", null, null, new Suite.Defaults(trials, threshold, 4), null, null,
                new Suite.Gates(minScore, 0.0), List.of(cases));
    }

    private static TestCase expects(String id, String word) {
        return new TestCase(id, null, null, id, null, null, List.of(Assertion.of("contains", "value", word)));
    }

    /** Answers "good" on trials listed in {@code goodTrials}, "bad" otherwise. */
    private static AgentAdapter trialAgent(int... goodTrials) {
        return req -> {
            for (int g : goodTrials) if (g == req.trial()) return Trace.ofOutput("good");
            return Trace.ofOutput("bad");
        };
    }

    @Test
    void passRatePassAtKAndPassHatK() {
        RunReport r = new EvalRunner().run(suite(4, 0.5, null, expects("c", "good")), trialAgent(1, 3));
        CaseResult c = r.cases().get(0);
        assertEquals(4, c.trials());
        assertEquals(0.5, c.passRate(), 1e-9);
        assertTrue(c.passAtK());
        assertFalse(c.passHatK());
        assertTrue(c.passed()); // threshold 0.5
        assertTrue(r.gate().passed());
    }

    @Test
    void caseFailsBelowThresholdAndGateReportsIt() {
        RunReport r = new EvalRunner().run(suite(4, 0.75, null, expects("c", "good")), trialAgent(1, 3));
        assertFalse(r.cases().get(0).passed());
        assertFalse(r.gate().passed());
        assertTrue(r.gate().reasons().get(0).contains("'c'"));
    }

    @Test
    void minScoreGate() {
        Suite s = suite(1, 1.0, 0.5, expects("a", "good"), expects("b", "nope"));
        RunReport r = new EvalRunner().run(s, req -> Trace.ofOutput("good"));
        assertEquals(0.5, r.summary().score(), 1e-9);
        assertTrue(r.gate().passed(), "score 0.5 meets min_score 0.5");
        Suite strict = suite(1, 1.0, 0.6, expects("a", "good"), expects("b", "nope"));
        assertFalse(new EvalRunner().run(strict, req -> Trace.ofOutput("good")).gate().passed());
    }

    @Test
    void adapterExceptionsBecomeFailedTrials() {
        RunReport r = new EvalRunner().run(suite(2, 1.0, null, expects("c", "x")), req -> {
            throw new IllegalStateException("kaboom");
        });
        var t = r.cases().get(0).trialResults().get(0);
        assertFalse(t.passed());
        assertEquals("agent_error", t.grades().get(0).type());
        assertTrue(t.grades().get(0).reason().contains("kaboom"));
        assertEquals(0.0, t.score(), 1e-9);
    }

    @Test
    void trialsRunConcurrently() {
        AtomicInteger inFlight = new AtomicInteger(), peak = new AtomicInteger();
        AgentAdapter slow = req -> {
            peak.accumulateAndGet(inFlight.incrementAndGet(), Math::max);
            Thread.sleep(100);
            inFlight.decrementAndGet();
            return Trace.ofOutput("good");
        };
        new EvalRunner().run(suite(8, 1.0, null, expects("c", "good")), slow);
        assertTrue(peak.get() > 1, "expected parallel trials, peak=" + peak.get());
        assertTrue(peak.get() <= 4, "concurrency limit exceeded, peak=" + peak.get());
    }

    @Test
    void weightedTrialScore() {
        TestCase c = new TestCase("c", null, null, "x", 1, null, List.of(
                new Assertion("contains", null, 3.0, java.util.Map.of("value", "good")),
                new Assertion("contains", null, 1.0, java.util.Map.of("value", "missing"))));
        RunReport r = new EvalRunner().run(suite(1, 1.0, null, c), req -> Trace.ofOutput("good"));
        assertEquals(0.75, r.cases().get(0).trialResults().get(0).score(), 1e-9);
    }

    @Test
    void baselineDiffFlagsRegressionsNewAndRemovedCases() {
        Suite s = suite(4, 0.5, null, expects("stable", "good"), expects("drops", "good"));
        RunReport baseline = new EvalRunner().run(s, req -> Trace.ofOutput("good"));

        Suite s2 = suite(4, 0.5, null, expects("stable", "good"), expects("drops", "good"), expects("fresh", "good"));
        RunReport current = new EvalRunner().run(s2, req ->
                req.caseId().equals("drops") && req.trial() > 1 ? Trace.ofOutput("bad") : Trace.ofOutput("good"));

        Diff d = BaselineDiff.compare(baseline, current, 0.1);
        assertEquals(1, d.regressions().size(), d.regressions().toString());
        assertTrue(d.regressions().get(0).contains("drops"));
        assertEquals("new", d.cases().stream().filter(x -> x.id().equals("fresh")).findFirst().orElseThrow().status());
        assertFalse(Gates.evaluate(s2, current, d).passed());

        // Removed cases are listed but never regress.
        Diff back = BaselineDiff.compare(current, baseline, 1.0);
        assertTrue(back.cases().stream().anyMatch(x -> x.id().equals("fresh") && x.status().equals("removed")));
    }

    @Test
    void resultsJsonRoundTrips() throws Exception {
        RunReport r = new EvalRunner().run(suite(2, 1.0, null, expects("c", "good")), trialAgent(1, 2));
        RunReport back = Json.MAPPER.readValue(Json.write(r), RunReport.class);
        assertEquals(r.summary(), back.summary());
        assertEquals(r.cases().get(0).passRate(), back.cases().get(0).passRate());
        assertEquals("good", back.cases().get(0).trialResults().get(0).trace().output());
    }

    @Test
    void traceParserHandlesJsonPlainTextAndLogNoise() {
        assertEquals("hi", TraceParser.parse("{\"output\":\"hi\",\"steps\":[]}").output());
        assertEquals("just text", TraceParser.parse("just text\n").output());
        Trace t = TraceParser.parse("INFO starting\nDEBUG x\n{\"output\":\"done\",\"steps\":[{\"type\":\"tool\",\"name\":\"t\"}]}");
        assertEquals("done", t.output());
        assertEquals(1, t.toolCalls().size());
        assertEquals("{\"answer\": 1}", TraceParser.parse("{\"answer\": 1}").output()); // JSON without 'output' is output
    }
}

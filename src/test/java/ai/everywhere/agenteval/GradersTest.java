package ai.everywhere.agenteval;

import ai.everywhere.agenteval.grader.Grader;
import ai.everywhere.agenteval.grader.GraderRegistry;
import ai.everywhere.agenteval.grader.Judge;
import ai.everywhere.agenteval.grader.LlmJudgeGrader;
import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.GradeResult;
import ai.everywhere.agenteval.model.Step;
import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.model.TestCase;
import ai.everywhere.agenteval.model.Trace;
import ai.everywhere.agenteval.model.Usage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GradersTest {
    private final GraderRegistry reg = new GraderRegistry();

    private static final Suite SUITE = new Suite("t", null, null, null, null,
            new Suite.Pricing(3.0, 15.0), null, List.of());
    private static final TestCase CASE = new TestCase("c", null, null, "What's the weather in Austin?", null, null, null);

    private static Trace weatherTrace() {
        return new Trace("It is 31°C and sunny in Austin.", List.of(
                Step.llm("plan", 100, 20),
                Step.tool("get_weather", Map.of("city", "Austin", "units", "c"), Map.of("temp_c", 31)),
                Step.llm("answer", 200, 30)), null, 400L, null, Map.of("status", 200));
    }

    private GradeResult grade(Assertion a, Trace t) {
        return grade(a, t, null);
    }

    private GradeResult grade(Assertion a, Trace t, Judge judge) {
        return reg.grade(a, new Grader.Context(SUITE, CASE, t, t.latencyMs() == null ? 0 : t.latencyMs(), judge));
    }

    private void pass(Assertion a, Trace t) {
        GradeResult g = grade(a, t);
        assertTrue(g.passed(), "expected pass: " + a + " -> " + g.reason());
    }

    private void fail(Assertion a, Trace t) {
        GradeResult g = grade(a, t);
        assertFalse(g.passed(), "expected fail: " + a + " -> " + g.reason());
    }

    @Test
    void outputGraders() {
        Trace t = weatherTrace();
        pass(Assertion.of("contains", "value", "austin"), t);
        fail(Assertion.of("contains", "value", "austin", "case_sensitive", true), t);
        pass(Assertion.of("contains", "values", List.of("31", "sunny")), t);
        fail(Assertion.of("contains", "values", List.of("31", "rain")), t);
        pass(Assertion.of("not_contains", "value", "rain"), t);
        fail(Assertion.of("not_contains", "values", List.of("rain", "SUNNY")), t);
        pass(Assertion.of("equals", "value", "  It is 31°C and sunny in Austin.  "), t);
        fail(Assertion.of("equals", "value", "it is 31°c and sunny in austin."), t);
        pass(Assertion.of("equals", "value", "it is 31°c and sunny in austin.", "case_sensitive", false), t);
        pass(Assertion.of("regex", "pattern", "\\b31°C\\b"), t);
        fail(Assertion.of("regex", "pattern", "^31"), t);
        fail(Assertion.of("regex", "pattern", "("), t); // invalid regex fails, never throws
    }

    @Test
    void jsonGraders() {
        Trace t = Trace.ofOutput("{\"answer\": {\"temp\": 31, \"city\": \"Austin\"}, \"ok\": true}");
        pass(Assertion.of("json_valid"), t);
        fail(Assertion.of("json_valid"), Trace.ofOutput("not json"));
        pass(Assertion.of("json_path", "pointer", "/answer/temp", "equals", 31), t);
        pass(Assertion.of("json_path", "pointer", "/answer/temp", "equals", 31.0), t);
        pass(Assertion.of("json_path", "pointer", "/answer/temp", "equals", "31"), t);
        fail(Assertion.of("json_path", "pointer", "/answer/temp", "equals", 30), t);
        pass(Assertion.of("json_path", "pointer", "/ok", "exists", true), t);
        pass(Assertion.of("json_path", "pointer", "/missing", "exists", false), t);
        fail(Assertion.of("json_path", "pointer", "/missing", "equals", 1), t);
        pass(Assertion.of("json_path", "pointer", "/answer/city", "matches", "^Aus"), t);
        fail(Assertion.of("json_path", "pointer", "answer", "exists", true), t); // bad pointer syntax
    }

    @Test
    void toolCalledMatchesArgsAsSubset() {
        Trace t = weatherTrace();
        pass(Assertion.of("tool_called", "tool", "get_weather"), t);
        pass(Assertion.of("tool_called", "tool", "get_weather", "args", Map.of("city", "Austin")), t);
        fail(Assertion.of("tool_called", "tool", "get_weather", "args", Map.of("city", "Seattle")), t);
        fail(Assertion.of("tool_called", "tool", "get_weather", "args", Map.of("country", "US")), t);
        fail(Assertion.of("tool_called", "tool", "web_search"), t);
        fail(Assertion.of("tool_called", "tool", "get_weather", "min_times", 2), t);
        pass(Assertion.of("tool_called", "tool", "get_weather", "max_times", 1), t);
    }

    @Test
    void argsMatchingIsNumericAndNested() {
        Trace t = new Trace("ok", List.of(Step.tool("search",
                Map.of("limit", 10, "filter", Map.of("lang", "en", "year", 2026)), null)), null, null, null, null);
        pass(Assertion.of("tool_called", "tool", "search", "args", Map.of("limit", 10.0)), t);
        pass(Assertion.of("tool_called", "tool", "search", "args", Map.of("limit", "10")), t);
        pass(Assertion.of("tool_called", "tool", "search", "args", Map.of("filter", Map.of("lang", "en"))), t);
        fail(Assertion.of("tool_called", "tool", "search", "args", Map.of("filter", Map.of("lang", "fr"))), t);
    }

    @Test
    void trajectoryGraders() {
        Trace t = weatherTrace();
        pass(Assertion.of("tool_not_called", "tool", "admin_delete_all"), t);
        fail(Assertion.of("tool_not_called", "tool", "get_weather"), t);
        pass(Assertion.of("max_steps", "value", 3), t);
        fail(Assertion.of("max_steps", "value", 2), t);
        pass(Assertion.of("max_tool_calls", "value", 1), t);
        fail(Assertion.of("max_tool_calls", "value", 0), t);
        pass(Assertion.of("no_errors"), t);
        fail(Assertion.of("no_errors"), t.withError("boom"));
    }

    @Test
    void toolOrder() {
        Trace t = new Trace("x", List.of(Step.tool("a", null, null), Step.tool("b", null, null),
                Step.tool("c", null, null)), null, null, null, null);
        pass(Assertion.of("tool_order", "sequence", List.of("a", "c")), t);
        fail(Assertion.of("tool_order", "sequence", List.of("c", "a")), t);
        fail(Assertion.of("tool_order", "sequence", List.of("a", "c"), "strict", true), t);
        pass(Assertion.of("tool_order", "sequence", List.of("a", "b", "c"), "strict", true), t);
    }

    @Test
    void noLoopsDetectsRepeatedIdenticalCalls() {
        Step s = Step.tool("get_weather", Map.of("city", "Austin"), null);
        Trace three = new Trace("x", List.of(s, s, s), null, null, null, null);
        fail(Assertion.of("no_loops"), three);
        pass(Assertion.of("no_loops", "max_repeats", 3), three);
        Trace varied = new Trace("x", List.of(s, Step.tool("get_weather", Map.of("city", "Seattle"), null), s),
                null, null, null, null);
        pass(Assertion.of("no_loops"), varied);
    }

    @Test
    void stepErrorsCanBeAllowed() {
        Trace t = new Trace("x", List.of(new Step("tool", "flaky_api", null, null, "503", null, null)),
                null, null, null, null);
        fail(Assertion.of("no_errors"), t);
        pass(Assertion.of("no_errors", "allow_tool_errors", true), t);
    }

    @Test
    void tracePathReadsMetadata() {
        Trace t = weatherTrace();
        pass(Assertion.of("trace_path", "pointer", "/metadata/status", "equals", 200), t);
        fail(Assertion.of("trace_path", "pointer", "/metadata/status", "equals", 401), t);
        pass(Assertion.of("trace_path", "pointer", "/steps/1/name", "equals", "get_weather"), t);
    }

    @Test
    void budgetGraders() {
        Trace t = weatherTrace(); // 300 in, 50 out, 400 ms
        assertEquals(new Usage(300, 50), t.totalUsage());
        pass(Assertion.of("max_tokens", "value", 350), t);
        fail(Assertion.of("max_tokens", "value", 349), t);
        pass(Assertion.of("max_latency_ms", "value", 400), t);
        fail(Assertion.of("max_latency_ms", "value", 399), t);
        // cost = (300*3 + 50*15)/1e6 = 0.00165
        pass(Assertion.of("max_cost_usd", "value", 0.00165), t);
        fail(Assertion.of("max_cost_usd", "value", 0.0016), t);
    }

    @Test
    void declaredUsageOverridesStepSum() {
        Trace t = new Trace("x", List.of(Step.llm("a", 100, 100)), new Usage(5, 5), null, null, null);
        assertEquals(10, t.totalUsage().total());
    }

    @Test
    void graderErrorsBecomeFailuresNotCrashes() {
        GradeResult g = grade(Assertion.of("max_steps"), weatherTrace()); // missing 'value'
        assertFalse(g.passed());
        assertTrue(g.reason().contains("value"), g.reason());
        assertFalse(grade(Assertion.of("no_such_type"), weatherTrace()).passed());
    }

    @Test
    void llmJudgeUsesThresholdAndHandlesFailures() {
        Assertion a = Assertion.of("llm_judge", "rubric", "States the temperature", "threshold", 0.8);
        assertTrue(grade(a, weatherTrace(), p -> new Judge.Verdict(0.9, "good")).passed());
        GradeResult low = grade(a, weatherTrace(), p -> new Judge.Verdict(0.5, "vague"));
        assertFalse(low.passed());
        assertEquals(0.5, low.score(), 1e-9);
        assertFalse(grade(a, weatherTrace(), p -> { throw new RuntimeException("network"); }).passed());
        assertFalse(grade(a, weatherTrace(), null).passed()); // no judge configured
    }

    @Test
    void judgePromptContainsRubricOutputAndOptionalTrajectory() {
        Grader.Context ctx = new Grader.Context(SUITE, CASE, weatherTrace(), 0, null);
        String withTools = LlmJudgeGrader.buildPrompt(ctx, "Mentions the city", true);
        assertTrue(withTools.contains("Mentions the city"));
        assertTrue(withTools.contains("It is 31°C"));
        assertTrue(withTools.contains("get_weather"));
        assertFalse(LlmJudgeGrader.buildPrompt(ctx, "r", false).contains("get_weather"));
    }

    @Test
    void parseVerdictToleratesProseAndFences() {
        assertEquals(0.75, LlmJudgeGrader.parseVerdict("{\"score\": 0.75, \"reason\": \"ok\"}").score(), 1e-9);
        Judge.Verdict v = LlmJudgeGrader.parseVerdict("Sure!\n```json\n{\"reason\": \"fine\", \"score\": 1}\n```");
        assertEquals(1.0, v.score(), 1e-9);
        assertEquals("fine", v.reason());
        boolean threw = false;
        try {
            LlmJudgeGrader.parseVerdict("I think it's good");
        } catch (IllegalStateException e) {
            threw = true;
        }
        assertTrue(threw);
    }
}

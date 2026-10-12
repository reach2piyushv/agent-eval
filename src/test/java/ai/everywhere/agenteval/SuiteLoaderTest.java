package ai.everywhere.agenteval;

import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.suite.SuiteLoader;
import ai.everywhere.agenteval.suite.SuiteLoader.SuiteException;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SuiteLoaderTest {
    private final SuiteLoader loader = new SuiteLoader(Map.of("MODEL", "judge-model-x", "EMPTY", "")::get);

    private static final String MIN = """
            name: s
            agent: { type: command, command: [echo, hi] }
            cases:
              - id: a
                input: hello
                assert:
                  - type: contains
                    value: hi
            """;

    @Test
    void parsesMinimalSuiteWithDefaults() {
        Suite s = loader.parse(MIN, "min");
        assertEquals("s", s.name());
        assertEquals(1, s.defaults().trials());
        assertEquals(1.0, s.defaults().passThreshold());
        assertEquals(1, s.cases().size());
        assertEquals("contains", s.cases().get(0).assertions().get(0).getType());
        assertEquals("hi", s.cases().get(0).assertions().get(0).str("value"));
    }

    @Test
    void interpolatesEnvWithDefaults() {
        assertEquals("judge-model-x", loader.interpolate("${MODEL}"));
        assertEquals("fallback", loader.interpolate("${NOPE:-fallback}"));
        assertEquals("fallback", loader.interpolate("${EMPTY:-fallback}"));
        assertEquals("", loader.interpolate("${NOPE}"));
        assertEquals("a $5 b", loader.interpolate("a $5 b"));
    }

    @Test
    void unknownKeysAreErrors() {
        String typo = MIN.replace("cases:", "defualts: { trials: 3 }\ncases:");
        SuiteException e = assertThrows(SuiteException.class, () -> loader.parse(typo, "typo"));
        assertTrue(e.getMessage().contains("defualts"), e.getMessage());
    }

    @Test
    void unknownAssertionTypeIsAnError() {
        String bad = MIN.replace("type: contains", "type: containz");
        SuiteException e = assertThrows(SuiteException.class, () -> loader.parse(bad, "bad"));
        assertTrue(e.getMessage().contains("containz"), e.getMessage());
    }

    @Test
    void duplicateIdsAndMissingAssertionsAreErrors() {
        String dup = MIN + """
                  - id: a
                    input: again
                """;
        SuiteException e = assertThrows(SuiteException.class, () -> loader.parse(dup, "dup"));
        assertTrue(e.getMessage().contains("duplicate case id 'a'"), e.getMessage());
        assertTrue(e.getMessage().contains("has no assertions"), e.getMessage());
    }

    @Test
    void llmJudgeRequiresModelAndCostRequiresPricing() {
        String judge = MIN.replace(
                "      - type: contains\n        value: hi",
                "      - type: llm_judge\n        rubric: polite\n      - type: max_cost_usd\n        value: 0.1");
        assertTrue(judge.contains("llm_judge"));
        SuiteException e = assertThrows(SuiteException.class, () -> loader.parse(judge, "j"));
        assertTrue(e.getMessage().contains("judge.model"), e.getMessage());
        assertTrue(e.getMessage().contains("pricing"), e.getMessage());

        String ok = judge.replace("cases:", "judge: { model: ${MODEL} }\npricing: { input_per_mtok: 1, output_per_mtok: 2 }\ncases:");
        Suite s = loader.parse(ok, "ok");
        assertEquals("judge-model-x", s.judge().model());
        assertEquals("ANTHROPIC_API_KEY", s.judge().apiKeyEnv());
    }

    @Test
    void agentIsRequiredExceptForProgrammaticUse() {
        String noAgent = MIN.replace("agent: { type: command, command: [echo, hi] }\n", "");
        assertThrows(SuiteException.class, () -> loader.parse(noAgent, "x"));
        assertEquals("s", loader.parse(noAgent, "x", true).name());
    }

    @Test
    void invalidThresholdsAreRejected() {
        String bad = MIN.replace("cases:", "defaults: { pass_threshold: 1.5 }\ncases:");
        assertThrows(SuiteException.class, () -> loader.parse(bad, "x"));
    }

    @Test
    void shippedExamplesAreValid() {
        new SuiteLoader().load(Path.of("examples/demo/suite.yaml"));
        new SuiteLoader().load(Path.of("examples/python-agent/suite.yaml"));
        new SuiteLoader(Map.of("AGENT_EVAL_JUDGE_MODEL", "m")::get).load(Path.of("examples/mcp-gateway/gateway-probe.yaml"));
        new SuiteLoader(Map.of("AGENT_EVAL_JUDGE_MODEL", "m")::get).load(Path.of("examples/mcp-gateway/agent-via-gateway.yaml"));
    }
}

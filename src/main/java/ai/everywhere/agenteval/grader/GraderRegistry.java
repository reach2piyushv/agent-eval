package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.GradeResult;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Maps assertion {@code type} to its grader. Custom graders can be registered by Java users. */
public final class GraderRegistry {
    private static final Map<String, Grader> BUILT_IN = new LinkedHashMap<>();

    static {
        // output
        BUILT_IN.put("contains", OutputGraders::contains);
        BUILT_IN.put("not_contains", OutputGraders::notContains);
        BUILT_IN.put("equals", OutputGraders::equalsOutput);
        BUILT_IN.put("regex", OutputGraders::regex);
        BUILT_IN.put("json_valid", OutputGraders::jsonValid);
        BUILT_IN.put("json_path", OutputGraders::jsonPath);
        // trajectory
        BUILT_IN.put("tool_called", TrajectoryGraders::toolCalled);
        BUILT_IN.put("tool_not_called", TrajectoryGraders::toolNotCalled);
        BUILT_IN.put("tool_order", TrajectoryGraders::toolOrder);
        BUILT_IN.put("max_steps", TrajectoryGraders::maxSteps);
        BUILT_IN.put("max_tool_calls", TrajectoryGraders::maxToolCalls);
        BUILT_IN.put("no_loops", TrajectoryGraders::noLoops);
        BUILT_IN.put("no_errors", TrajectoryGraders::noErrors);
        BUILT_IN.put("trace_path", TrajectoryGraders::tracePath);
        // budget
        BUILT_IN.put("max_tokens", BudgetGraders::maxTokens);
        BUILT_IN.put("max_latency_ms", BudgetGraders::maxLatency);
        BUILT_IN.put("max_cost_usd", BudgetGraders::maxCost);
        // model-graded
        BUILT_IN.put("llm_judge", LlmJudgeGrader::grade);
    }

    /** Assertion types the suite validator accepts. Includes types registered at runtime. */
    public static final Set<String> KNOWN_TYPES = Collections.synchronizedSet(new java.util.LinkedHashSet<>(BUILT_IN.keySet()));

    private final Map<String, Grader> graders = new LinkedHashMap<>(BUILT_IN);

    public GraderRegistry register(String type, Grader grader) {
        graders.put(type, grader);
        KNOWN_TYPES.add(type);
        return this;
    }

    /** Grades one assertion; grader exceptions (e.g. bad params) become failed grades, never crashes. */
    public GradeResult grade(Assertion a, Grader.Context ctx) {
        Grader g = graders.get(a.getType());
        if (g == null) return GradeResult.fail(a, "unknown assertion type '" + a.getType() + "'");
        try {
            return g.grade(a, ctx);
        } catch (RuntimeException e) {
            return GradeResult.fail(a, "grader error: " + e.getMessage());
        }
    }
}

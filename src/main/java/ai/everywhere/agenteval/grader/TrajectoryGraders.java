package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.GradeResult;
import ai.everywhere.agenteval.model.Step;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Graders over the steps an agent took (SPEC §6.2). */
final class TrajectoryGraders {
    private TrajectoryGraders() {}

    static GradeResult toolCalled(Assertion a, Grader.Context ctx) {
        String tool = a.requireStr("tool");
        Map<String, Object> args = a.map("args");
        int min = a.has("min_times") ? (int) a.requireNum("min_times") : 1;
        Integer max = a.has("max_times") ? (int) a.requireNum("max_times") : null;

        List<Step> sameName = ctx.trace().toolCalls().stream().filter(s -> tool.equals(s.name())).toList();
        long matching = sameName.stream().filter(s -> Matchers.argsSubset(args, s.args())).count();

        if (matching < min) {
            String detail;
            if (sameName.isEmpty()) {
                detail = "'" + tool + "' was never called; tools called: " + calledNames(ctx);
            } else {
                detail = "'" + tool + "' called " + sameName.size() + "x but args did not match " + Json.write(args)
                        + "; actual args: " + sameName.stream().map(s -> Json.write(s.args())).toList();
            }
            return GradeResult.fail(a, detail + (min > 1 ? " (needed ≥" + min + ")" : ""));
        }
        if (max != null && matching > max)
            return GradeResult.fail(a, "'" + tool + "' called " + matching + "x, max allowed " + max);
        return GradeResult.pass(a, "'" + tool + "' called " + matching + "x with matching args");
    }

    static GradeResult toolNotCalled(Assertion a, Grader.Context ctx) {
        String tool = a.requireStr("tool");
        long n = ctx.trace().toolCalls().stream().filter(s -> tool.equals(s.name())).count();
        return n == 0 ? GradeResult.pass(a, "'" + tool + "' was not called")
                : GradeResult.fail(a, "'" + tool + "' was called " + n + "x but must never be called");
    }

    @SuppressWarnings("unchecked")
    static GradeResult toolOrder(Assertion a, Grader.Context ctx) {
        Object raw = a.raw("sequence");
        if (!(raw instanceof List<?> l) || l.isEmpty())
            return GradeResult.fail(a, "tool_order needs a non-empty 'sequence' list");
        List<String> seq = ((List<Object>) l).stream().map(String::valueOf).toList();
        List<String> actual = ctx.trace().toolCalls().stream().map(Step::name).toList();
        boolean strict = a.bool("strict", false);
        boolean ok;
        if (strict) {
            ok = actual.equals(seq);
        } else {
            int i = 0;
            for (String name : actual) if (i < seq.size() && seq.get(i).equals(name)) i++;
            ok = i == seq.size();
        }
        return ok ? GradeResult.pass(a, "tool order " + seq + (strict ? " (exact)" : " found"))
                : GradeResult.fail(a, "expected " + (strict ? "exactly " : "in order ") + seq + ", actual " + actual);
    }

    static GradeResult maxSteps(Assertion a, Grader.Context ctx) {
        int max = (int) a.requireNum("value");
        int n = ctx.trace().steps().size();
        return n <= max ? GradeResult.pass(a, n + " steps ≤ " + max)
                : GradeResult.fail(a, n + " steps > max " + max);
    }

    static GradeResult maxToolCalls(Assertion a, Grader.Context ctx) {
        int max = (int) a.requireNum("value");
        int n = ctx.trace().toolCalls().size();
        return n <= max ? GradeResult.pass(a, n + " tool calls ≤ " + max)
                : GradeResult.fail(a, n + " tool calls > max " + max + ": " + calledNames(ctx));
    }

    static GradeResult noLoops(Assertion a, Grader.Context ctx) {
        int maxRepeats = a.has("max_repeats") ? (int) a.requireNum("max_repeats") : 2;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Step s : ctx.trace().toolCalls()) {
            counts.merge(s.name() + Json.write(Json.tree(s.args())), 1, Integer::sum);
        }
        Map<String, Integer> loops = counts.entrySet().stream().filter(e -> e.getValue() > maxRepeats)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (x, y) -> x, LinkedHashMap::new));
        return loops.isEmpty() ? GradeResult.pass(a, "no identical call repeated more than " + maxRepeats + "x")
                : GradeResult.fail(a, "repeated identical calls (possible loop): " + loops);
    }

    static GradeResult noErrors(Assertion a, Grader.Context ctx) {
        if (ctx.trace().error() != null) return GradeResult.fail(a, "agent error: " + ctx.trace().error());
        if (!a.bool("allow_tool_errors", false)) {
            List<String> errs = ctx.trace().steps().stream().filter(s -> s.error() != null)
                    .map(s -> s.name() + ": " + s.error()).toList();
            if (!errs.isEmpty()) return GradeResult.fail(a, "step errors: " + errs);
        }
        return GradeResult.pass(a, "no errors");
    }

    static GradeResult tracePath(Assertion a, Grader.Context ctx) {
        return PointerMatch.check(a, Json.tree(ctx.trace()), "trace");
    }

    private static List<String> calledNames(Grader.Context ctx) {
        return ctx.trace().toolCalls().stream().map(Step::name).toList();
    }
}

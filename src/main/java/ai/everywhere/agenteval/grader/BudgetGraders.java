package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.GradeResult;
import ai.everywhere.agenteval.model.Usage;

import java.util.Locale;

/** Cost, token and latency budgets (SPEC §6.3). */
final class BudgetGraders {
    private BudgetGraders() {}

    static GradeResult maxTokens(Assertion a, Grader.Context ctx) {
        long max = (long) a.requireNum("value");
        long n = ctx.trace().totalUsage().total();
        return n <= max ? GradeResult.pass(a, n + " tokens ≤ " + max)
                : GradeResult.fail(a, n + " tokens > budget " + max);
    }

    static GradeResult maxLatency(Assertion a, Grader.Context ctx) {
        long max = (long) a.requireNum("value");
        long ms = ctx.latencyMs();
        return ms <= max ? GradeResult.pass(a, ms + " ms ≤ " + max + " ms")
                : GradeResult.fail(a, ms + " ms > budget " + max + " ms");
    }

    static GradeResult maxCost(Assertion a, Grader.Context ctx) {
        if (ctx.suite().pricing() == null) return GradeResult.fail(a, "suite has no 'pricing' block");
        double max = a.requireNum("value");
        Usage u = ctx.trace().totalUsage();
        double cost = ctx.suite().pricing().cost(u);
        String c = String.format(Locale.ROOT, "$%.5f", cost);
        String m = String.format(Locale.ROOT, "$%.5f", max);
        return cost <= max ? GradeResult.pass(a, c + " ≤ " + m)
                : GradeResult.fail(a, c + " > budget " + m + " (" + u.total() + " tokens)");
    }
}

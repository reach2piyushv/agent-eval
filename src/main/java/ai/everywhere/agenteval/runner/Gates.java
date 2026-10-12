package ai.everywhere.agenteval.runner;

import ai.everywhere.agenteval.model.Results.CaseResult;
import ai.everywhere.agenteval.model.Results.Diff;
import ai.everywhere.agenteval.model.Results.Gate;
import ai.everywhere.agenteval.model.Results.RunReport;
import ai.everywhere.agenteval.model.Suite;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** CI gate (SPEC §8): score ≥ min_score, every case passes its threshold, and no regressions. */
public final class Gates {
    private Gates() {}

    public static Gate evaluate(Suite suite, RunReport report, Diff diff) {
        List<String> reasons = new ArrayList<>();
        double min = suite.gates().minScore();
        double score = report.summary().score();
        if (score + 1e-9 < min) {
            reasons.add(String.format(Locale.ROOT, "score %.3f is below min_score %.3f", score, min));
        }
        // With no explicit min_score, every case must meet its own pass_threshold.
        if (min == 0.0) {
            for (CaseResult c : report.cases()) {
                if (!c.passed()) reasons.add(String.format(Locale.ROOT,
                        "case '%s' pass rate %.2f below threshold %.2f", c.id(), c.passRate(), c.passThreshold()));
            }
        }
        if (diff != null) reasons.addAll(diff.regressions());
        return new Gate(reasons.isEmpty(), reasons);
    }
}

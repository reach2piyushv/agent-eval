package ai.everywhere.agenteval.runner;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Results.CaseDiff;
import ai.everywhere.agenteval.model.Results.CaseResult;
import ai.everywhere.agenteval.model.Results.Diff;
import ai.everywhere.agenteval.model.Results.RunReport;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Compares a run against a baseline results.json (SPEC §8). */
public final class BaselineDiff {
    private BaselineDiff() {}

    public static RunReport load(Path resultsJson) {
        try {
            return Json.MAPPER.readValue(resultsJson.toFile(), RunReport.class);
        } catch (IOException e) {
            throw new IllegalArgumentException("cannot read baseline " + resultsJson + ": " + e.getMessage(), e);
        }
    }

    public static Diff compare(RunReport baseline, RunReport current, double maxRegression) {
        Map<String, CaseResult> base = new LinkedHashMap<>();
        for (CaseResult c : baseline.cases()) base.put(c.id(), c);
        List<CaseDiff> diffs = new ArrayList<>();
        List<String> regressions = new ArrayList<>();

        for (CaseResult cur : current.cases()) {
            CaseResult b = base.remove(cur.id());
            if (b == null) {
                diffs.add(new CaseDiff(cur.id(), null, cur.passRate(), null, "new"));
                continue;
            }
            double delta = EvalRunner.round(cur.passRate() - b.passRate());
            boolean flipped = b.passed() && !cur.passed();
            String status;
            if (delta < -maxRegression - 1e-9 || flipped) {
                status = "regressed";
                regressions.add(String.format(Locale.ROOT, "case '%s' regressed: pass rate %.2f -> %.2f%s",
                        cur.id(), b.passRate(), cur.passRate(), flipped ? " (now failing)" : ""));
            } else if (delta > 1e-9 || (!b.passed() && cur.passed())) {
                status = "improved";
            } else {
                status = "unchanged";
            }
            diffs.add(new CaseDiff(cur.id(), b.passRate(), cur.passRate(), delta, status));
        }
        for (CaseResult removed : base.values()) {
            diffs.add(new CaseDiff(removed.id(), removed.passRate(), null, null, "removed"));
        }
        double bs = baseline.summary().score(), cs = current.summary().score();
        return new Diff(baseline.runId(), bs, cs, EvalRunner.round(cs - bs), diffs, regressions);
    }
}

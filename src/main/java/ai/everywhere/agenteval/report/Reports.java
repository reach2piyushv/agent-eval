package ai.everywhere.agenteval.report;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Results.CaseDiff;
import ai.everywhere.agenteval.model.Results.CaseResult;
import ai.everywhere.agenteval.model.Results.RunReport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Writes results.json + report.html and renders the console summary. */
public final class Reports {
    private Reports() {}

    public static void write(RunReport report, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        Files.writeString(outDir.resolve("results.json"), Json.pretty(report));
        Files.writeString(outDir.resolve("report.html"), HtmlReport.render(report));
    }

    public static String console(RunReport r) {
        StringBuilder sb = new StringBuilder();
        var s = r.summary();
        sb.append('\n').append("Suite: ").append(r.suite()).append("   run ").append(r.runId()).append('\n');
        sb.append(String.format(Locale.ROOT, "Score: %.1f%%   Cases: %d/%d passed   Tokens: %,d%s   Latency p50/p95: %d/%d ms%n",
                s.score() * 100, s.passedCases(), s.cases(), s.totalTokens(),
                s.totalCostUsd() == null ? "" : String.format(Locale.ROOT, "   Cost: $%.4f", s.totalCostUsd()),
                s.latencyP50Ms(), s.latencyP95Ms()));
        for (CaseResult c : r.cases()) {
            if (c.passed()) continue;
            sb.append("  ✗ ").append(c.id()).append(String.format(Locale.ROOT, "  (pass rate %.2f)%n", c.passRate()));
            c.trialResults().stream().filter(t -> !t.passed()).findFirst().ifPresent(t ->
                    t.grades().stream().filter(g -> !g.passed()).forEach(g ->
                            sb.append("      - ").append(g.assertion()).append(": ").append(g.reason()).append('\n')));
        }
        if (r.diff() != null) {
            sb.append(String.format(Locale.ROOT, "Baseline %s: score %.3f -> %.3f (%+.3f)%n",
                    r.diff().baselineRunId(), r.diff().baselineScore(), r.diff().currentScore(), r.diff().scoreDelta()));
            for (CaseDiff d : r.diff().cases()) {
                if (!"unchanged".equals(d.status())) sb.append("  ").append(d.status()).append(": ").append(d.id()).append('\n');
            }
        }
        sb.append(r.gate().passed() ? "GATE: PASSED" : "GATE: FAILED");
        if (!r.gate().passed()) r.gate().reasons().forEach(x -> sb.append("\n  - ").append(x));
        return sb.append('\n').toString();
    }
}

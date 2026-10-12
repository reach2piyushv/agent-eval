package ai.everywhere.agenteval.report;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Results.CaseDiff;
import ai.everywhere.agenteval.model.Results.CaseResult;
import ai.everywhere.agenteval.model.Results.GradeResult;
import ai.everywhere.agenteval.model.Results.RunReport;
import ai.everywhere.agenteval.model.Results.TrialResult;
import ai.everywhere.agenteval.model.Step;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Self-contained HTML report: no external assets, works offline and as a CI artifact. */
public final class HtmlReport {
    private HtmlReport() {}

    private static final String CSS = """
            :root{--bg:#fafaf9;--fg:#1c1917;--muted:#78716c;--card:#fff;--line:#e7e5e4;--ok:#15803d;--okbg:#dcfce7;
            --bad:#b91c1c;--badbg:#fee2e2;--warn:#a16207;--bar:#e7e5e4;--code:#f5f5f4}
            @media (prefers-color-scheme:dark){:root{--bg:#1c1917;--fg:#f5f5f4;--muted:#a8a29e;--card:#292524;--line:#44403c;
            --ok:#4ade80;--okbg:#14532d;--bad:#f87171;--badbg:#7f1d1d;--warn:#facc15;--bar:#44403c;--code:#0c0a09}}
            *{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:14px/1.5 system-ui,-apple-system,Segoe UI,sans-serif}
            main{max-width:1100px;margin:0 auto;padding:24px 16px 64px}h1{font-size:22px;margin:0 0 4px}
            .sub{color:var(--muted);margin-bottom:20px}.tiles{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:12px;margin-bottom:20px}
            .tile{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:12px 14px}
            .tile .k{color:var(--muted);font-size:12px;text-transform:uppercase;letter-spacing:.04em}.tile .v{font-size:22px;font-weight:600}
            .gate{padding:12px 14px;border-radius:10px;margin-bottom:20px;font-weight:600}.gate.ok{background:var(--okbg);color:var(--ok)}
            .gate.bad{background:var(--badbg);color:var(--bad)}.gate ul{margin:6px 0 0;font-weight:400}
            .tbl{overflow-x:auto;border-radius:10px}table{width:100%;min-width:760px;border-collapse:collapse;background:var(--card);border:1px solid var(--line);border-radius:10px;overflow:hidden}
            th,td{text-align:left;padding:8px 10px;border-bottom:1px solid var(--line);vertical-align:top}th{font-size:12px;color:var(--muted);font-weight:600}
            .pill{display:inline-block;padding:1px 8px;border-radius:999px;font-size:12px;font-weight:600}
            .pass{background:var(--okbg);color:var(--ok)}.fail{background:var(--badbg);color:var(--bad)}
            .bar{height:8px;background:var(--bar);border-radius:4px;min-width:80px;overflow:hidden}.bar i{display:block;height:100%;background:var(--ok)}
            .bar.low i{background:var(--bad)}.tag{color:var(--muted);font-size:12px;margin-right:6px}
            details{margin:4px 0}summary{cursor:pointer}.grades{margin:6px 0 10px;padding:0;list-style:none}
            .grades li{padding:2px 0}.grades .r{color:var(--muted)}pre{background:var(--code);padding:10px;border-radius:8px;overflow:auto;max-height:320px;font-size:12px;white-space:pre-wrap;word-break:break-word}
            .steps{font-family:ui-monospace,Menlo,Consolas,monospace;font-size:12px}.steps div{padding:1px 0}
            h2{font-size:16px;margin:28px 0 10px}.regressed{color:var(--bad);font-weight:600}.improved{color:var(--ok);font-weight:600}
            """;

    public static String render(RunReport r) {
        var s = r.summary();
        StringBuilder h = new StringBuilder(32_000);
        h.append("<!doctype html><html lang=en><head><meta charset=utf-8>")
                .append("<meta name=viewport content='width=device-width,initial-scale=1'>")
                .append("<title>Agent Eval · ").append(esc(r.suite())).append("</title><style>").append(CSS)
                .append("</style></head><body><main>");
        h.append("<h1>").append(esc(r.suite())).append("</h1>");
        h.append("<div class=sub>Run ").append(esc(r.runId())).append(" · ").append(esc(r.startedAt()))
                .append(" · ").append(esc(r.agent())).append("</div>");

        h.append("<div class=tiles>");
        tile(h, "Score", pct(s.score()));
        tile(h, "Cases passed", s.passedCases() + " / " + s.cases());
        tile(h, "Tokens", String.format(Locale.ROOT, "%,d", s.totalTokens()));
        if (s.totalCostUsd() != null) tile(h, "Cost", String.format(Locale.ROOT, "$%.4f", s.totalCostUsd()));
        tile(h, "Latency p50 / p95", s.latencyP50Ms() + " / " + s.latencyP95Ms() + " ms");
        tile(h, "Duration", String.format(Locale.ROOT, "%.1f s", r.durationMs() / 1000.0));
        h.append("</div>");

        boolean ok = r.gate() == null || r.gate().passed();
        h.append("<div class='gate ").append(ok ? "ok" : "bad").append("'>Gate ").append(ok ? "passed" : "failed");
        if (!ok) {
            h.append("<ul>");
            r.gate().reasons().forEach(x -> h.append("<li>").append(esc(x)).append("</li>"));
            h.append("</ul>");
        }
        h.append("</div>");

        Map<String, CaseDiff> diffById = new HashMap<>();
        if (r.diff() != null) r.diff().cases().forEach(d -> diffById.put(d.id(), d));

        h.append("<div class=tbl><table><thead><tr><th>Case</th><th>Result</th><th>Pass rate</th><th>pass@k / pass^k</th>");
        if (r.diff() != null) h.append("<th>vs baseline</th>");
        h.append("<th>Details</th></tr></thead><tbody>");
        for (CaseResult c : r.cases()) {
            h.append("<tr><td><b>").append(esc(c.id())).append("</b>");
            if (c.description() != null) h.append("<div class=tag>").append(esc(c.description())).append("</div>");
            if (!c.tags().isEmpty()) {
                h.append("<div>");
                c.tags().forEach(t -> h.append("<span class=tag>#").append(esc(t)).append("</span>"));
                h.append("</div>");
            }
            h.append("</td><td><span class='pill ").append(c.passed() ? "pass'>PASS" : "fail'>FAIL").append("</span></td>");
            h.append("<td><div class='bar").append(c.passed() ? "" : " low").append("'><i style='width:")
                    .append(Math.round(c.passRate() * 100)).append("%'></i></div>")
                    .append(pct(c.passRate())).append(" of ").append(c.trials()).append("</td>");
            h.append("<td>").append(c.passAtK() ? "✓" : "✗").append(" / ").append(c.passHatK() ? "✓" : "✗").append("</td>");
            if (r.diff() != null) {
                CaseDiff d = diffById.get(c.id());
                h.append("<td class='").append(d == null ? "" : esc(d.status())).append("'>")
                        .append(d == null ? "" : esc(d.status()) + (d.delta() == null ? "" : String.format(Locale.ROOT, " (%+.2f)", d.delta())))
                        .append("</td>");
            }
            h.append("<td>");
            boolean opened = false;
            for (TrialResult t : c.trialResults()) {
                trial(h, t, !t.passed() && !opened);
                if (!t.passed()) opened = true;
            }
            h.append("</td></tr>");
        }
        h.append("</tbody></table></div>");
        h.append("<h2>Raw results</h2><details><summary>results.json</summary><pre>")
                .append(esc(Json.pretty(r.summary()))).append("</pre></details>");
        h.append("</main></body></html>");
        return h.toString();
    }

    private static void trial(StringBuilder h, TrialResult t, boolean open) {
        h.append("<details").append(open ? " open" : "").append("><summary>Trial ").append(t.trial()).append(" · ")
                .append("<span class='pill ").append(t.passed() ? "pass'>pass" : "fail'>fail").append("</span> · ")
                .append(t.latencyMs()).append(" ms · ").append(t.usage().total()).append(" tok</summary>");
        h.append("<ul class=grades>");
        for (GradeResult g : t.grades()) {
            h.append("<li>").append(g.passed() ? "✓ " : "✗ ").append("<b>").append(esc(g.assertion())).append("</b> ")
                    .append("<span class=r>").append(esc(g.reason())).append("</span></li>");
        }
        h.append("</ul>");
        if (!t.trace().steps().isEmpty()) {
            h.append("<div class=steps>");
            for (Step st : t.trace().steps()) {
                h.append("<div>").append(st.isTool() ? "🔧 " : "💬 ").append(esc(st.name()));
                if (st.isTool()) h.append(' ').append(esc(Json.write(st.args())));
                if (st.error() != null) h.append(" <span class=regressed>error: ").append(esc(st.error())).append("</span>");
                h.append("</div>");
            }
            h.append("</div>");
        }
        h.append("<pre>").append(esc(t.trace().output().isEmpty() ? "(no output)" : t.trace().output())).append("</pre>");
        h.append("</details>");
    }

    private static void tile(StringBuilder h, String k, String v) {
        h.append("<div class=tile><div class=k>").append(esc(k)).append("</div><div class=v>").append(esc(v)).append("</div></div>");
    }

    private static String pct(double d) {
        return String.format(Locale.ROOT, "%.0f%%", d * 100);
    }

    static String esc(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            switch (c) {
                case '<' -> b.append("&lt;");
                case '>' -> b.append("&gt;");
                case '&' -> b.append("&amp;");
                case '"' -> b.append("&quot;");
                case '\'' -> b.append("&#39;");
                default -> b.append(c);
            }
        }
        return b.toString();
    }
}

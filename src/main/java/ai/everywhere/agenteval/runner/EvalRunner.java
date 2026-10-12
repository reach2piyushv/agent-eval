package ai.everywhere.agenteval.runner;

import ai.everywhere.agenteval.adapter.AgentAdapter;
import ai.everywhere.agenteval.adapter.AgentAdapter.AgentRequest;
import ai.everywhere.agenteval.grader.Grader;
import ai.everywhere.agenteval.grader.GraderRegistry;
import ai.everywhere.agenteval.grader.Judge;
import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.CaseResult;
import ai.everywhere.agenteval.model.Results.Gate;
import ai.everywhere.agenteval.model.Results.GradeResult;
import ai.everywhere.agenteval.model.Results.RunReport;
import ai.everywhere.agenteval.model.Results.Summary;
import ai.everywhere.agenteval.model.Results.TrialResult;
import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.model.TestCase;
import ai.everywhere.agenteval.model.Trace;
import ai.everywhere.agenteval.model.Usage;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

/** Runs every case k times against an adapter, grades each trial, and aggregates (SPEC §7). */
public final class EvalRunner {
    private final GraderRegistry graders;
    private final Judge judge;
    private final Consumer<String> log;

    public EvalRunner(GraderRegistry graders, Judge judge, Consumer<String> log) {
        this.graders = graders == null ? new GraderRegistry() : graders;
        this.judge = judge;
        this.log = log == null ? s -> {} : log;
    }

    public EvalRunner() {
        this(null, null, null);
    }

    public RunReport run(Suite suite, AgentAdapter adapter) {
        Instant started = Instant.now();
        long t0 = System.nanoTime();
        Semaphore permits = new Semaphore(Math.max(1, suite.defaults().concurrency()));

        List<CaseResult> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            // Submit every trial of every case up front so slow cases don't serialize the run.
            List<List<Future<TrialResult>>> futures = new ArrayList<>();
            for (TestCase c : suite.cases()) {
                List<Future<TrialResult>> fs = new ArrayList<>();
                for (int k = 1; k <= suite.trialsFor(c); k++) {
                    final int trial = k;
                    fs.add(pool.submit(() -> {
                        permits.acquire();
                        try {
                            return runTrial(suite, c, trial, adapter);
                        } finally {
                            permits.release();
                        }
                    }));
                }
                futures.add(fs);
            }
            for (int i = 0; i < suite.cases().size(); i++) {
                TestCase c = suite.cases().get(i);
                List<TrialResult> trials = new ArrayList<>();
                for (Future<TrialResult> f : futures.get(i)) trials.add(join(f));
                CaseResult cr = aggregate(suite, c, trials);
                log.accept(String.format("%s %-40s %d/%d trials passed",
                        cr.passed() ? "PASS" : "FAIL", c.id(),
                        trials.stream().filter(TrialResult::passed).count(), trials.size()));
                results.add(cr);
            }
        }

        long durationMs = (System.nanoTime() - t0) / 1_000_000;
        Summary summary = summarize(suite, results);
        String runId = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC).format(started);
        RunReport report = new RunReport(suite.name(), runId, started.toString(), durationMs,
                adapter.describe(), summary, null, null, results);
        return report.withGateAndDiff(Gates.evaluate(suite, report, null), null);
    }

    TrialResult runTrial(Suite suite, TestCase c, int trial, AgentAdapter adapter) {
        long start = System.nanoTime();
        Trace trace;
        try {
            trace = adapter.run(new AgentRequest(c.id(), trial, c.input()));
            if (trace == null) trace = Trace.ofError("adapter returned no trace", null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            trace = Trace.ofError("interrupted", null);
        } catch (Exception e) {
            trace = Trace.ofError(e.getClass().getSimpleName() + ": " + e.getMessage(), null);
        }
        long measured = (System.nanoTime() - start) / 1_000_000;
        long latency = trace.latencyMs() != null ? trace.latencyMs() : measured;
        trace = trace.withLatency(latency);

        Grader.Context ctx = new Grader.Context(suite, c, trace, latency, judge);
        List<GradeResult> grades = new ArrayList<>();
        if (trace.error() != null) {
            grades.add(new GradeResult("agent", "agent_error", false, 0.0, trace.error()));
        }
        for (Assertion a : c.assertions()) grades.add(graders.grade(a, ctx));

        boolean passed = grades.stream().allMatch(GradeResult::passed);
        double totalW = 0, gotW = 0;
        for (int i = 0; i < c.assertions().size(); i++) {
            Assertion a = c.assertions().get(i);
            GradeResult g = grades.get(i + (trace.error() != null ? 1 : 0));
            totalW += a.getWeight();
            gotW += a.getWeight() * g.score();
        }
        double score = totalW == 0 ? (passed ? 1 : 0) : gotW / totalW;
        if (trace.error() != null) score = 0;
        Usage usage = trace.totalUsage();
        Double cost = suite.pricing() == null ? null : suite.pricing().cost(usage);
        return new TrialResult(trial, passed, round(score), latency, usage, cost, grades, trace);
    }

    static CaseResult aggregate(Suite suite, TestCase c, List<TrialResult> trials) {
        long passed = trials.stream().filter(TrialResult::passed).count();
        double rate = trials.isEmpty() ? 0 : (double) passed / trials.size();
        double threshold = suite.thresholdFor(c);
        return new CaseResult(c.id(), c.description(), c.tags(), trials.size(), round(rate),
                passed > 0, passed == trials.size(), threshold, rate + 1e-9 >= threshold, trials);
    }

    static Summary summarize(Suite suite, List<CaseResult> cases) {
        int passedCases = (int) cases.stream().filter(CaseResult::passed).count();
        double score = cases.stream().mapToDouble(CaseResult::passRate).average().orElse(0);
        List<TrialResult> all = cases.stream().flatMap(c -> c.trialResults().stream()).toList();
        long tokens = all.stream().mapToLong(t -> t.usage().total()).sum();
        Double cost = suite.pricing() == null ? null
                : round6(all.stream().map(TrialResult::costUsd).filter(Objects::nonNull).mapToDouble(d -> d).sum());
        List<Long> lat = all.stream().map(TrialResult::latencyMs).sorted(Comparator.naturalOrder()).toList();
        return new Summary(cases.size(), passedCases, round(score), tokens, cost, pct(lat, 50), pct(lat, 95));
    }

    private static long pct(List<Long> sorted, int p) {
        if (sorted.isEmpty()) return 0;
        int idx = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
    }

    private static TrialResult join(Future<TrialResult> f) {
        try {
            return f.get();
        } catch (Exception e) {
            throw new IllegalStateException("trial execution failed", e);
        }
    }

    static double round(double d) {
        return Math.round(d * 10_000) / 10_000.0;
    }

    private static double round6(double d) {
        return Math.round(d * 1_000_000) / 1_000_000.0;
    }

    /** Re-exported for callers that only hold a report. */
    public static Gate gate(Suite suite, RunReport r) {
        return Gates.evaluate(suite, r, r.diff());
    }
}

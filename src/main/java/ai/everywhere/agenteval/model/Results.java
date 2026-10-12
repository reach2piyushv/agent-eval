package ai.everywhere.agenteval.model;

import java.util.List;

/** Result types written to results.json (SPEC §10). */
public final class Results {
    private Results() {}

    public record GradeResult(String assertion, String type, boolean passed, double score, String reason) {
        public static GradeResult pass(Assertion a, String reason) {
            return new GradeResult(a.label(), a.getType(), true, 1.0, reason);
        }

        public static GradeResult fail(Assertion a, String reason) {
            return new GradeResult(a.label(), a.getType(), false, 0.0, reason);
        }

        public static GradeResult scored(Assertion a, boolean passed, double score, String reason) {
            return new GradeResult(a.label(), a.getType(), passed, score, reason);
        }
    }

    public record TrialResult(int trial, boolean passed, double score, long latencyMs,
                              Usage usage, Double costUsd, List<GradeResult> grades, Trace trace) {}

    public record CaseResult(String id, String description, List<String> tags, int trials,
                             double passRate, boolean passAtK, boolean passHatK,
                             double passThreshold, boolean passed, List<TrialResult> trialResults) {}

    public record Summary(int cases, int passedCases, double score, long totalTokens,
                          Double totalCostUsd, long latencyP50Ms, long latencyP95Ms) {}

    public record Gate(boolean passed, List<String> reasons) {}

    public record CaseDiff(String id, Double baselinePassRate, Double currentPassRate,
                           Double delta, String status) {}

    public record Diff(String baselineRunId, double baselineScore, double currentScore,
                       double scoreDelta, List<CaseDiff> cases, List<String> regressions) {}

    public record RunReport(String suite, String runId, String startedAt, long durationMs,
                            String agent, Summary summary, Gate gate, Diff diff,
                            List<CaseResult> cases) {

        public RunReport withGateAndDiff(Gate g, Diff d) {
            return new RunReport(suite, runId, startedAt, durationMs, agent, summary, g, d, cases);
        }
    }
}

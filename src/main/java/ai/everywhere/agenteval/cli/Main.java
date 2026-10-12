package ai.everywhere.agenteval.cli;

import ai.everywhere.agenteval.adapter.Adapters;
import ai.everywhere.agenteval.adapter.AgentAdapter;
import ai.everywhere.agenteval.grader.AnthropicJudge;
import ai.everywhere.agenteval.grader.Judge;
import ai.everywhere.agenteval.model.Results.Diff;
import ai.everywhere.agenteval.model.Results.RunReport;
import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.model.TestCase;
import ai.everywhere.agenteval.report.Reports;
import ai.everywhere.agenteval.runner.BaselineDiff;
import ai.everywhere.agenteval.runner.EvalRunner;
import ai.everywhere.agenteval.runner.Gates;
import ai.everywhere.agenteval.suite.SuiteLoader;

import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** CLI entry point (SPEC §9). Exit codes: 0 gate passed, 1 gate failed, 2 usage/config error. */
public final class Main {
    public static final String VERSION = "0.1.0";

    private static final String USAGE = """
            agent-eval %s — pytest for agents

            Usage:
              agent-eval run <suite.yaml> [--out DIR] [--baseline results.json]
                                          [--trials N] [--tags a,b] [--concurrency N] [--quiet]
              agent-eval validate <suite.yaml>
              agent-eval diff <baseline.json> <current.json> [--max-regression X]
              agent-eval --version

            Exit codes: 0 gate passed · 1 gate failed · 2 configuration/usage error
            """.formatted(VERSION);

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        System.exit(run(args, out, err));
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 0 || Set.of("-h", "--help", "help").contains(args[0])) {
            out.print(USAGE);
            return args.length == 0 ? 2 : 0;
        }
        if (Set.of("-v", "--version").contains(args[0])) {
            out.println("agent-eval " + VERSION);
            return 0;
        }
        try {
            Opts o = Opts.parse(Arrays.copyOfRange(args, 1, args.length));
            return switch (args[0]) {
                case "run" -> cmdRun(o, out, err);
                case "validate" -> cmdValidate(o, out);
                case "diff" -> cmdDiff(o, out);
                default -> {
                    err.println("unknown command '" + args[0] + "'\n");
                    err.print(USAGE);
                    yield 2;
                }
            };
        } catch (SuiteLoader.SuiteException | IllegalArgumentException e) {
            err.println("error: " + e.getMessage());
            return 2;
        } catch (Exception e) {
            err.println("error: " + e);
            return 2;
        }
    }

    private static int cmdRun(Opts o, PrintStream out, PrintStream err) throws Exception {
        Path suitePath = o.positional(0, "suite.yaml");
        Suite suite = new SuiteLoader().load(suitePath);

        if (o.has("trials") || o.has("concurrency")) {
            Suite.Defaults d = suite.defaults();
            suite = suite.withDefaults(new Suite.Defaults(
                    o.has("trials") ? o.intOpt("trials") : d.trials(), d.passThreshold(),
                    o.has("concurrency") ? o.intOpt("concurrency") : d.concurrency()));
            if (o.has("trials")) {
                int k = o.intOpt("trials");
                suite = suite.withCases(suite.cases().stream().map(c -> new TestCase(c.id(), c.description(), c.tags(),
                        c.input(), k, c.passThreshold(), c.assertions())).toList());
            }
        }
        if (o.has("tags")) {
            Set<String> tags = Arrays.stream(o.str("tags").split(",")).map(String::strip).collect(Collectors.toSet());
            suite = suite.withCases(suite.cases().stream().filter(c -> c.tags().stream().anyMatch(tags::contains)).toList());
            if (suite.cases().isEmpty()) throw new IllegalArgumentException("no cases match tags " + tags);
        }

        Judge judge = null;
        boolean needsJudge = suite.cases().stream().flatMap(c -> c.assertions().stream())
                .anyMatch(a -> "llm_judge".equals(a.getType()));
        if (needsJudge) judge = AnthropicJudge.from(suite.judge());

        File suiteDir = suitePath.toAbsolutePath().getParent().toFile();
        AgentAdapter adapter = Adapters.fromSuite(suite, suiteDir);
        boolean quiet = o.has("quiet");
        out.println("Running " + suite.cases().size() + " cases against " + adapter.describe());

        RunReport report = new EvalRunner(null, judge, quiet ? null : out::println).run(suite, adapter);

        Diff diff = null;
        if (o.has("baseline")) {
            RunReport base = BaselineDiff.load(Path.of(o.str("baseline")));
            diff = BaselineDiff.compare(base, report, suite.gates().maxRegression());
        }
        report = report.withGateAndDiff(Gates.evaluate(suite, report, diff), diff);

        Path outDir = Path.of(o.has("out") ? o.str("out") : "eval-out");
        Reports.write(report, outDir);
        out.print(Reports.console(report));
        out.println("Report: " + outDir.resolve("report.html").toAbsolutePath());
        return report.gate().passed() ? 0 : 1;
    }

    private static int cmdValidate(Opts o, PrintStream out) {
        Path p = o.positional(0, "suite.yaml");
        Suite s = new SuiteLoader().load(p);
        long assertions = s.cases().stream().mapToLong(c -> c.assertions().size()).sum();
        out.printf("OK: suite '%s' — %d cases, %d assertions, agent=%s%n", s.name(), s.cases().size(), assertions,
                s.agent() == null ? "-" : s.agent().type());
        return 0;
    }

    private static int cmdDiff(Opts o, PrintStream out) {
        RunReport base = BaselineDiff.load(o.positional(0, "baseline.json"));
        RunReport cur = BaselineDiff.load(o.positional(1, "current.json"));
        double tol = o.has("max-regression") ? Double.parseDouble(o.str("max-regression")) : 0.0;
        Diff d = BaselineDiff.compare(base, cur, tol);
        out.printf("score %.3f -> %.3f (%+.3f)%n", d.baselineScore(), d.currentScore(), d.scoreDelta());
        d.cases().forEach(c -> out.printf("  %-10s %s%n", c.status(), c.id()));
        d.regressions().forEach(r -> out.println("REGRESSION: " + r));
        return d.regressions().isEmpty() ? 0 : 1;
    }

    /** Tiny argument parser: positionals plus --key value / --flag. */
    record Opts(List<String> positionals, Map<String, String> options) {
        private static final Set<String> FLAGS = Set.of("quiet");

        static Opts parse(String[] args) {
            List<String> pos = new ArrayList<>();
            Map<String, String> opts = new HashMap<>();
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                if (a.startsWith("--")) {
                    String key = a.substring(2);
                    String val = null;
                    int eq = key.indexOf('=');
                    if (eq >= 0) {
                        val = key.substring(eq + 1);
                        key = key.substring(0, eq);
                    } else if (!FLAGS.contains(key)) {
                        if (i + 1 >= args.length) throw new IllegalArgumentException("--" + key + " needs a value");
                        val = args[++i];
                    }
                    opts.put(key, val == null ? "true" : val);
                } else {
                    pos.add(a);
                }
            }
            return new Opts(pos, opts);
        }

        boolean has(String k) { return options.containsKey(k); }

        String str(String k) { return options.get(k); }

        int intOpt(String k) {
            try {
                return Integer.parseInt(options.get(k));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("--" + k + " must be an integer");
            }
        }

        Path positional(int i, String name) {
            if (positionals.size() <= i) throw new IllegalArgumentException("missing argument <" + name + ">");
            Path p = Path.of(positionals.get(i));
            if (!Files.exists(p)) throw new IllegalArgumentException("file not found: " + p);
            return p;
        }
    }
}

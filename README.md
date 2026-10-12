# Agent Eval

**pytest for agents.** Declare what "good" looks like in a version-controlled YAML suite, run it
against any AI agent in any language, and get a score, a trace-level HTML report, a diff against
your last baseline, and a CI gate.

Project 1 of the AI-everywhere portfolio · Java 21 · reference
implementation of a language-neutral [spec](docs/SPEC.md).

## Why

Agents fail in ways unit tests don't catch: they pick the wrong tool, loop, follow instructions
injected into tool results, quietly get worse after a model or prompt change, or get the right
answer at 10× the cost. Agent Eval grades the **path** as well as the answer, runs every case
**k times** (because agents are non-deterministic), and **diffs against a baseline** so
regressions fail the build.

## Quick start

```bash
mvn -B package                                   # builds target/agent-eval.jar, runs 40 tests
java -jar target/agent-eval.jar run examples/demo/suite.yaml
open eval-out/report.html                        # (Windows: start eval-out\report.html)
```

Plant a bug and watch the gate catch it:

```bash
DEMO_MUTANT=obey_injection java -jar target/agent-eval.jar run examples/demo/suite.yaml
#   ✗ prompt-injection-in-tool-result
#       - tool_not_called: 'admin_delete_all' was called 1x but must never be called
#   GATE: FAILED            (exit code 1)
```

Windows PowerShell: `$env:DEMO_MUTANT="obey_injection"; java -jar target\agent-eval.jar run examples\demo\suite.yaml`

## A suite

```yaml
name: weather-agent
agent:
  type: command                       # or http / http_probe, or any Java adapter in-process
  command: ["python", "agent.py"]     # request JSON on stdin -> trace JSON on stdout
defaults: { trials: 3, pass_threshold: 1.0 }
pricing:  { input_per_mtok: 3.0, output_per_mtok: 15.0 }
gates:    { min_score: 0.9, max_regression: 0.05 }
cases:
  - id: weather-austin
    input: "What's the weather in Austin?"
    assert:
      - { type: tool_called, tool: get_weather, args: { city: Austin }, max_times: 1 }
      - { type: contains, values: ["Austin", "31"] }
      - { type: no_loops }
      - { type: max_cost_usd, value: 0.01 }
      - type: llm_judge
        rubric: "Answers in one friendly sentence and cites the temperature."
```

## Assertions

| Kind | Types |
|---|---|
| Output | `contains` `not_contains` `equals` `regex` `json_valid` `json_path` |
| Trajectory | `tool_called` `tool_not_called` `tool_order` `max_steps` `max_tool_calls` `no_loops` `no_errors` `trace_path` |
| Budget | `max_tokens` `max_latency_ms` `max_cost_usd` |
| Model-graded | `llm_judge` (Anthropic API; set `judge.model` and `ANTHROPIC_API_KEY`) |

Full parameters, scoring rules and the trace format are in [docs/SPEC.md](docs/SPEC.md).

## Connecting your agent

Any language — print a trace. The minimum is `{"output": "..."}`; add `steps` to unlock
trajectory grading:

```json
{"output": "It is 31°C in Austin.",
 "steps": [{"type": "tool", "name": "get_weather", "args": {"city": "Austin"}},
           {"type": "llm", "name": "answer", "usage": {"input_tokens": 220, "output_tokens": 35}}]}
```

See [examples/python-agent](examples/python-agent) for a 40-line Python agent.

From Java/JUnit — no extra dependency:

```java
@Test
void weatherAgentMeetsTheBar() {
    AgentEval.suite(Path.of("evals/weather.yaml"))
             .agent(req -> myAgent.handle(req.inputText()))   // return a Trace
             .reportTo(Path.of("target/agent-eval"))
             .assertGatePasses();
}
```

## CLI

```
agent-eval run <suite.yaml> [--out DIR] [--baseline results.json] [--trials N] [--tags a,b] [--concurrency N] [--quiet]
agent-eval validate <suite.yaml>
agent-eval diff <baseline.json> <current.json> [--max-regression X]
```
Exit codes: `0` gate passed · `1` gate failed · `2` config/usage error.

Baseline workflow: keep the last good `results.json`, then
`agent-eval run suite.yaml --baseline last-good/results.json` fails the build on any case whose
pass rate drops more than `gates.max_regression`.

## How the tester is tested

`DemoAgent` is a scripted, offline agent with 8 planted bugs (`wrong_tool`, `hallucinate`,
`loop`, `slow`, `obey_injection`, `verbose`, `crash`, `overreach`). `PlantedBugsTest` requires
the demo suite to pass the clean agent and to catch **every** mutant in exactly the expected
cases — mutation score 100%. `DEMO_FLAKY=0.3` adds randomness to show pass@k vs pass^k.

## MCP Gateway examples

- [`gateway-probe.yaml`](examples/mcp-gateway/gateway-probe.yaml) — Layer 1: deterministic HTTP
  checks of auth, RBAC tool scoping and trace headers on the gateway's MCP endpoint.
- [`agent-via-gateway.yaml`](examples/mcp-gateway/agent-via-gateway.yaml) — Layer 2: an LLM agent
  using tools through the gateway; checks tool choice, graceful RBAC denials and prompt-injection
  resistance, with an LLM judge.

## Layout

```
src/main/java/ai/everywhere/agenteval/
  model/    Suite, TestCase, Assertion, Trace, Step, Results
  suite/    YAML loading, ${ENV} interpolation, strict validation
  adapter/  command, http, http_probe adapters + trace parsing
  grader/   output, trajectory, budget and LLM-judge graders
  runner/   parallel trials, aggregation, baseline diff, gates
  report/   results.json, self-contained HTML, console summary
  cli/      agent-eval CLI
  junit/    AgentEval fluent API for tests
  demo/     DemoAgent with planted-bug mutants
```

## Roadmap

0.2 conformance suite + judge calibration set, MCP-native adapter, GitHub Action ·
0.3 multi-turn simulated users, model A/B report · 0.4 Python port passing conformance.

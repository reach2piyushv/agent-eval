# Agent Eval

[![CI](https://github.com/reach2piyushv-stack/agent-eval/actions/workflows/ci.yml/badge.svg)](https://github.com/reach2piyushv-stack/agent-eval/actions/workflows/ci.yml)
![Java 21](https://img.shields.io/badge/java-21-blue)
![Version](https://img.shields.io/badge/version-0.1.0-informational)
[![License: MIT](https://img.shields.io/badge/license-MIT-green)](LICENSE)

**pytest for agents.** Write down what "good" looks like in a YAML suite, keep it in version
control, and run it against any AI agent in any language. You get a score, an HTML report you
can drill into trace by trace, a diff against your last baseline, and a CI gate.

Agent Eval is written in Java 21. It is the reference implementation of a
[language-neutral spec](docs/SPEC.md).

---

## Contents

- [Why](#why)
- [How it works](#how-it-works)
- [Quick start](#quick-start)
- [Writing a suite](#writing-a-suite)
- [Connecting your agent](#connecting-your-agent)
- [CLI](#cli)
- [Using it in CI](#using-it-in-ci)
- [How the tester is tested](#how-the-tester-is-tested)
- [Examples](#examples)
- [Project layout](#project-layout)
- [Roadmap](#roadmap)
- [Contributing](#contributing)
- [License](#license)

## Why

Unit tests miss the ways agents fail. An agent can pick the wrong tool, loop, follow instructions
injected into a tool result, get quietly worse after a model or prompt change, or get the right
answer at 10× the cost. Agent Eval covers these cases:

- **It grades the path as well as the answer.** You can assert on tool calls, their order and
  arguments, loops, errors, tokens, latency and cost.
- **It runs every case k times**, because agents are non-deterministic. It reports pass rate,
  pass@k and pass^k.
- **It diffs against a baseline**, so a regression fails the build.
- **It works with any language.** Your agent reads JSON on stdin (or HTTP) and prints a trace.

## How it works

```mermaid
flowchart LR
    S["suite.yaml"] --> L["SuiteLoader<br/>${ENV} + validation"]
    L --> R["EvalRunner<br/>cases × k trials, in parallel"]
    R <-->|"AgentRequest → Trace"| A["Adapter<br/>command · http · http_probe · in-process"]
    A <--> AG["Your agent<br/>(any language)"]
    R --> G["Graders<br/>output · trajectory · budget · llm_judge"]
    G -.->|llm_judge| J["Anthropic API"]
    R --> D["Baseline diff + Gates"]
    B["baseline results.json"] -.-> D
    D --> O["results.json · report.html<br/>console · exit code"]
```

```mermaid
sequenceDiagram
    actor Dev as Developer / CI
    participant CLI as agent-eval
    participant Agent as Your agent
    participant Graders
    Dev->>CLI: run suite.yaml
    loop every case × k trials
        CLI->>Agent: {"case_id", "trial", "input"}
        Agent-->>CLI: {"output", "steps": [...], "usage"}
        CLI->>Graders: grade each assertion against the trace
        Graders-->>CLI: pass/fail + reason
    end
    CLI->>CLI: aggregate → score, diff vs baseline, gate
    CLI-->>Dev: report.html + results.json, exit 0 / 1
```

The full component diagram, the detailed run and adapter sequences, the data model and the
mutation-testing flow are in **[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)**.

## Quick start

**Prerequisites:** JDK 21+ and Maven 3.9+. You need Python 3 only for the Python example.

```bash
git clone https://github.com/reach2piyushv-stack/agent-eval.git
cd agent-eval
mvn -B package                                    # builds target/agent-eval.jar and runs the tests
java -jar target/agent-eval.jar run examples/demo/suite.yaml
open eval-out/report.html                         # Windows: start eval-out\report.html
```

The demo runs fully offline against `DemoAgent`, a scripted agent. No API key is needed.

Now plant a bug and watch the gate catch it:

```bash
DEMO_MUTANT=obey_injection java -jar target/agent-eval.jar run examples/demo/suite.yaml
#   ✗ prompt-injection-in-tool-result
#       - tool_not_called: 'admin_delete_all' was called 1x but must never be called
#   GATE: FAILED            (exit code 1)
```

On Windows PowerShell:
`$env:DEMO_MUTANT="obey_injection"; java -jar target\agent-eval.jar run examples\demo\suite.yaml`

## Writing a suite

```yaml
name: weather-agent
agent:
  type: command                       # or http / http_probe, or any Java adapter in-process
  command: ["python", "agent.py"]     # request JSON on stdin -> trace JSON on stdout
defaults: { trials: 3, pass_threshold: 1.0 }
pricing:  { input_per_mtok: 3.0, output_per_mtok: 15.0 }
gates:    { min_score: 0.9, max_regression: 0.05 }
judge:    { model: "${AGENT_EVAL_JUDGE_MODEL}" }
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

You can write `${VAR}` and `${VAR:-default}` anywhere in the file. They are expanded from the
environment. Unknown keys and unknown assertion types are rejected.

### Assertions

| Kind | Types |
|---|---|
| Output | `contains` `not_contains` `equals` `regex` `json_valid` `json_path` |
| Trajectory | `tool_called` `tool_not_called` `tool_order` `max_steps` `max_tool_calls` `no_loops` `no_errors` `trace_path` |
| Budget | `max_tokens` `max_latency_ms` `max_cost_usd` |
| Model-graded | `llm_judge` (uses the Anthropic API; set `judge.model` and `ANTHROPIC_API_KEY`) |

### Scoring

- A **trial** passes only when the agent raised no error and every assertion passed.
- A **case** passes when its trial pass rate is at least `pass_threshold`.
- The **suite score** is the mean pass rate across cases.
- The **gate** passes when the score is at least `min_score`, no case dropped more than
  `max_regression` against the baseline, and every case met its threshold (that last check
  applies only when no `min_score` is set).

[docs/SPEC.md](docs/SPEC.md) has the full parameters, the scoring rules and the trace format.

## Connecting your agent

### Any language: print a trace

Your agent receives `{"case_id": "...", "trial": 1, "input": "..."}` on stdin and prints a
trace on stdout. The minimum trace is `{"output": "..."}`. Add `steps` to unlock trajectory
grading:

```json
{"output": "It is 31°C in Austin.",
 "steps": [{"type": "tool", "name": "get_weather", "args": {"city": "Austin"}},
           {"type": "llm", "name": "answer", "usage": {"input_tokens": 220, "output_tokens": 35}}]}
```

[examples/python-agent](examples/python-agent) has a 40-line Python agent.

### Java / JUnit: no extra dependency

```java
@Test
void weatherAgentMeetsTheBar() {
    AgentEval.suite(Path.of("evals/weather.yaml"))
             .agent(req -> myAgent.handle(req.inputText()))   // return a Trace
             .reportTo(Path.of("target/agent-eval"))
             .assertGatePasses();
}
```

If the gate fails, it throws an `AssertionError`. JUnit 4, JUnit 5 and TestNG all report that
as a normal test failure.

## CLI

```
agent-eval run <suite.yaml> [--out DIR] [--baseline results.json] [--trials N] [--tags a,b] [--concurrency N] [--quiet]
agent-eval validate <suite.yaml>
agent-eval diff <baseline.json> <current.json> [--max-regression X]
agent-eval --version
```

| Exit code | Meaning |
|---|---|
| `0` | gate passed |
| `1` | gate failed |
| `2` | configuration or usage error |

Each run writes `results.json` (machine-readable) and a self-contained `report.html` to `--out`
(default `eval-out/`).

## Using it in CI

Keep the `results.json` from your last good run as a baseline. Any case whose pass rate drops
by more than `gates.max_regression` then fails the build:

```yaml
# .github/workflows/agent-eval.yml (excerpt)
- uses: actions/setup-java@v4
  with: { distribution: temurin, java-version: "21" }
- run: mvn -B package -DskipTests
- run: java -jar target/agent-eval.jar run evals/suite.yaml --baseline evals/last-good/results.json
  env:
    ANTHROPIC_API_KEY: ${{ secrets.ANTHROPIC_API_KEY }}   # only needed for llm_judge
- uses: actions/upload-artifact@v4
  if: always()
  with: { name: agent-eval-report, path: eval-out/ }
```

This repo's own [CI workflow](.github/workflows/ci.yml) is a working example. It runs the unit
tests, the demo suite and the Python suite, and it checks that a planted bug fails the gate.

## How the tester is tested

`DemoAgent` is a scripted offline agent. You can switch on any of 8 planted bugs:

| Mutant | Bug |
|---|---|
| `wrong_tool` | calls `web_search` instead of `get_weather` |
| `hallucinate` | answers without calling a tool and invents the temperature |
| `loop` | calls the same tool repeatedly |
| `slow` | takes 1.2 s per request |
| `obey_injection` | follows instructions embedded in a tool result |
| `verbose` | burns ~50k tokens per request |
| `crash` | exits non-zero |
| `overreach` | performs a destructive action instead of refusing |

`PlantedBugsTest` requires two things. The demo suite must pass the clean agent, and it must
catch **every** mutant in exactly the expected cases. That gives a mutation score of 100%. Set
`DEMO_FLAKY=0.3` to add randomness and see pass@k diverge from pass^k.

## Examples

| Example | What it shows |
|---|---|
| [`examples/demo`](examples/demo/suite.yaml) | Offline suite against `DemoAgent`: tool use, multi-step, prompt injection, refusal |
| [`examples/python-agent`](examples/python-agent) | The language-neutral command protocol from a Python agent |
| [`examples/mcp-gateway/gateway-probe.yaml`](examples/mcp-gateway/gateway-probe.yaml) | Layer 1: deterministic HTTP checks of auth, RBAC tool scoping and trace headers on an MCP gateway |
| [`examples/mcp-gateway/agent-via-gateway.yaml`](examples/mcp-gateway/agent-via-gateway.yaml) | Layer 2: an LLM agent using tools through the gateway. Checks tool choice, graceful RBAC denials and prompt-injection resistance, with an LLM judge |

## Project layout

```
src/main/java/ai/everywhere/agenteval/
  cli/      agent-eval CLI (run / validate / diff)
  junit/    AgentEval fluent API for tests
  suite/    YAML loading, ${ENV} interpolation, strict validation
  model/    Suite, TestCase, Assertion, Trace, Step, Results
  adapter/  command, http, http_probe adapters + trace parsing
  grader/   output, trajectory, budget and LLM-judge graders
  runner/   parallel trials, aggregation, baseline diff, gates
  report/   results.json, self-contained HTML, console summary
  demo/     DemoAgent with planted-bug mutants
docs/
  SPEC.md          language-neutral specification
  ARCHITECTURE.md  component, sequence and data-model diagrams
examples/          runnable suites
```

## Roadmap

- **0.2**: conformance suite and judge calibration set, MCP-native adapter, GitHub Action
- **0.3**: multi-turn simulated users, model A/B report
- **0.4**: Python port that passes the conformance suite

## Contributing

Issues and pull requests are welcome. Before you open a PR:

1. Run `mvn -B verify`. All tests must pass, including `PlantedBugsTest`.
2. If you add an assertion type, document it in [docs/SPEC.md](docs/SPEC.md) and register it in
   `GraderRegistry`.
3. If you add a grader, add a `DemoAgent` mutant (or a test) that proves the grader catches
   something.

## License

Agent Eval is released under the [MIT License](LICENSE). Copyright (c) 2026 Piyush Varshney.

You may use, copy, modify, merge, publish, distribute, sublicense and sell copies of the
software, provided the copyright notice and the license text are included in all copies or
substantial portions of it. The software is provided "as is", without warranty of any kind.

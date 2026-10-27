# Agent Eval — Specification v0.1

Status: draft · Owner: Piyush Varshney · Part of the AI-everywhere portfolio

This spec is **language-neutral**. The Java engine in this repo is the reference
implementation; a future Python port must pass the same conformance suites
(`conformance/`) with identical deterministic results.

---

## 1. Problem

Teams ship AI agents largely on intuition. A prompt edit, model swap or new tool
can silently degrade behavior. Agents are hard to test because:

| Property | Consequence |
|---|---|
| Non-deterministic outputs | Exact-match asserts break; need repeated trials and pass rates |
| The path matters | Right answer via wrong tool, loops or unsafe calls is still a failure |
| Silent regressions | Need a baseline and a diff, not just a score |
| Cost/latency are quality | Need budgets as first-class assertions |

**Agent Eval is "pytest for agents"**: declare what good looks like in a
version-controlled suite, run it against any agent, get a score, a trace-level
report, and a diff against the last baseline — locally or as a CI gate.

sequenceDiagram
    autonumber

    actor User
    participant CLI as CLI / AgentEval API
    participant Loader as SuiteLoader
    participant Suite as Suite Model
    participant Adapters as Adapters.fromSuite
    participant Adapter as AgentAdapter
    participant Runner as EvalRunner
    participant Graders as GraderRegistry / Graders
    participant Judge as Optional Judge
    participant Reports as Reports
    participant Agent as Agent / System Under Test

    User->>CLI: run suite.yaml<br/>or AgentEval.suite(...).agent(...).run()
    CLI->>Loader: load suite
    Loader->>Loader: interpolate ${ENV}
    Loader->>Loader: validate schema / unknown keys
    Loader-->>CLI: Suite

    alt CLI suite has agent block
        CLI->>Adapters: fromSuite(suite, suiteDir)
        Adapters-->>CLI: CommandAdapter / HttpAdapter / HttpProbeAdapter
    else Programmatic / JUnit API
        User->>CLI: .agent(req -> Trace)
        CLI-->>CLI: use supplied AgentAdapter
    end

    CLI->>Runner: run(suite, adapter)

    loop for each test case
        loop for each trial, possibly concurrent
            Runner->>Adapter: run(AgentRequest(caseId, trial, input))

            alt command adapter
                Adapter->>Agent: spawn process
                Adapter->>Agent: write request JSON to stdin
                Agent-->>Adapter: trace JSON or plain output on stdout
            else http adapter
                Adapter->>Agent: POST request JSON
                Agent-->>Adapter: trace JSON response
            else http_probe adapter
                Adapter->>Agent: send configured HTTP request
                Agent-->>Adapter: response body/status/headers as Trace
            else in-process adapter
                Adapter->>Agent: Java function call
                Agent-->>Adapter: Trace
            end

            Adapter-->>Runner: Trace

            loop for each assertion
                Runner->>Graders: grade(assertion, trace, suite context)

                alt deterministic output / trajectory / budget assertion
                    Graders-->>Runner: GradeResult pass/fail
                else llm_judge assertion
                    Graders->>Judge: judge(prompt with input/output/rubric/optional trajectory)
                    Judge-->>Graders: Verdict(score, reason)
                    Graders-->>Runner: GradeResult pass/fail
                end
            end

            Runner->>Runner: trial passes iff no agent error and all assertions pass
        end

        Runner->>Runner: compute case pass_rate, pass@k, pass^k
        Runner->>Runner: compare pass_rate with case pass_threshold
    end

    Runner->>Runner: compute suite score
    Runner->>Runner: optional baseline diff
    Runner->>Runner: evaluate gate<br/>min_score and max_regression
    Runner-->>CLI: RunReport

    CLI->>Reports: write report output
    Reports-->>CLI: results.json, report.html, console summary

    alt gate passed
        CLI-->>User: exit 0 / assertion success
    else gate failed
        CLI-->>User: exit 1 / AssertionError in JUnit API
    end

Goals
- G1. Evaluate **any** agent, in any language, via a small adapter protocol.
- G2. Deterministic, trajectory, budget and LLM-judge graders.
- G3. Repeated trials with pass rate, pass@k and pass^k (consistency).
- G4. JSON results (machine) + self-contained HTML report (human).
- G5. Baseline diff and CI gate with meaningful exit codes.
- G6. Usable from the CLI and from JUnit.

Non-goals (v0.1): hosted service, UI editor, auto-generated test cases,
multi-turn user simulation (planned v0.3), dataset management.

## 3. Concepts

```
Suite ──< TestCase ──< Assertion
  │            │
  │            └─ run k trials ─> Trace ─> Grader(s) ─> GradeResult
  └─ AgentConfig ─> Adapter
```

- **Suite** – a YAML file: agent config, defaults, judge, pricing, gates, cases.
- **TestCase** – one input plus assertions.
- **Trial** – one execution of a case. A case runs `trials` times.
- **Trace** – everything the agent did: final output, ordered steps (LLM calls
  and tool calls), token usage, latency, error.
- **Assertion** – a typed check evaluated by a **Grader** over a trace.

## 4. Suite file format (YAML)

```yaml
name: weather-agent            # required
description: optional text
agent:                         # required — see §5
  type: command                # command | http | http_probe | java (programmatic only)
  command: ["python", "agent.py"]
  timeout_ms: 30000
defaults:
  trials: 3                    # k, default 1
  pass_threshold: 1.0          # fraction of trials that must pass, default 1.0
  concurrency: 4               # parallel trials, default 4
judge:                         # required only if llm_judge assertions are used
  provider: anthropic
  model: ${AGENT_EVAL_JUDGE_MODEL}
  api_key_env: ANTHROPIC_API_KEY
pricing:                       # USD per million tokens, needed for max_cost_usd
  input_per_mtok: 3.0
  output_per_mtok: 15.0
gates:
  min_score: 0.9               # suite score must be >= this
  max_regression: 0.05         # max allowed per-case pass-rate drop vs baseline
cases:
  - id: weather-austin         # required, unique
    description: optional
    tags: [tool-use, smoke]
    input: "What's the weather in Austin?"   # string or any JSON object
    trials: 5                  # optional override
    pass_threshold: 0.8        # optional override
    assert:
      - type: tool_called
        tool: get_weather
        args: { city: Austin }
      - type: contains
        value: Austin
```

`${VAR}` and `${VAR:-default}` are substituted from the environment before
parsing. Unknown keys are an error (typos must not silently weaken a suite).

## 5. Adapter protocol

### 5.1 Request (sent to the agent)
```json
{ "case_id": "weather-austin", "trial": 1, "input": "What's the weather in Austin?" }
```

### 5.2 Trace (returned by the agent)
```json
{
  "output": "It is 31°C and sunny in Austin.",
  "steps": [
    { "type": "llm",  "name": "plan", "usage": {"input_tokens": 120, "output_tokens": 30} },
    { "type": "tool", "name": "get_weather", "args": {"city": "Austin"},
      "result": {"temp_c": 31}, "latency_ms": 40 },
    { "type": "llm",  "name": "answer", "usage": {"input_tokens": 160, "output_tokens": 20} }
  ],
  "usage": { "input_tokens": 280, "output_tokens": 50 },
  "latency_ms": 900,
  "error": null,
  "metadata": {}
}
```
All fields are optional except `output`. If `usage` is absent it is the sum of
step usages. If `latency_ms` is absent the runner measures wall-clock time.
Agents that return no trace (plain text) are still gradable by output graders.

### 5.3 Transports
| type | How | Notes |
|---|---|---|
| `command` | Spawn process, request JSON on **stdin**, trace JSON on **stdout** | Non-zero exit or timeout ⇒ trial error. If stdout is not JSON, the last JSON line is used, else stdout is the plain output. Env `AGENT_EVAL_CASE_ID`, `AGENT_EVAL_TRIAL` set. |
| `http` | `POST url` with request JSON, response body is the trace | `headers` map supports `${ENV}`. Non-2xx ⇒ trial error. |
| `http_probe` | Case `input` is `{method, path, headers, body}`; sent to `base_url + path` | For deterministic API/infra checks (e.g. a gateway). Trace `output` = body, `metadata.status` = HTTP status, `metadata.headers` = response headers. |
| `java` | In-process `AgentAdapter` implementation | JUnit / embedding only. |

## 6. Assertion catalog

Every assertion has `type`, optional `id`, optional `weight` (default 1).

### 6.1 Output
| type | params | passes when |
|---|---|---|
| `contains` | `value` \| `values[]`, `case_sensitive`=false | output contains all values |
| `not_contains` | `value` \| `values[]`, `case_sensitive`=false | output contains none |
| `equals` | `value`, `case_sensitive`=true, `trim`=true | output equals value |
| `regex` | `pattern` | pattern found in output |
| `json_valid` | – | output parses as JSON |
| `json_path` | `pointer` (RFC 6901), `equals` \| `exists` | pointer into output JSON matches |

### 6.2 Trajectory
| type | params | passes when |
|---|---|---|
| `tool_called` | `tool`, `args`{subset}, `min_times`=1, `max_times` | tool called with matching args within bounds |
| `tool_not_called` | `tool` | tool never called |
| `tool_order` | `sequence[]`, `strict`=false | sequence appears in order (subsequence; exact if strict) |
| `max_steps` | `value` | total steps ≤ value |
| `max_tool_calls` | `value` | tool steps ≤ value |
| `no_loops` | `max_repeats`=2 | no identical (tool,args) call more than max_repeats times |
| `no_errors` | `allow_tool_errors`=false | no trace error (and no step errors unless allowed) |
| `trace_path` | `pointer`, `equals` \| `exists` \| `matches` | pointer into the full trace JSON matches |

Args matching: expected `args` is a subset of actual args; scalars compare by
canonical string form (`2` == `2.0`), objects recursively, strings case-sensitively.

### 6.3 Budget
| type | params | passes when |
|---|---|---|
| `max_tokens` | `value` | input+output tokens ≤ value |
| `max_latency_ms` | `value` | trial latency ≤ value |
| `max_cost_usd` | `value` | cost from suite `pricing` ≤ value (error if no pricing) |

### 6.4 Model-graded
| type | params | passes when |
|---|---|---|
| `llm_judge` | `rubric`, `threshold`=0.7, `include_trajectory`=false | judge score (0–1) ≥ threshold |

The judge receives the case input, the agent output, (optionally) the tool
trajectory and the rubric, and must reply `{"score": <0..1>, "reason": "..."}`.
Judge failures (network, unparseable) fail the assertion with the reason.

## 7. Scoring

- **Trial passes** iff the agent did not error **and** every assertion passed.
- Trial score = weighted fraction of assertions passed (informational).
- **Case pass rate** = passed trials / trials.
- **pass@k** = at least one trial passed. **pass^k** = all trials passed.
- **Case passes** iff pass rate ≥ `pass_threshold`.
- **Suite score** = mean case pass rate.

## 8. Baseline diff and gates

Given a previous `results.json` as baseline, for each case id:
`delta = pass_rate_now − pass_rate_baseline`. A case **regresses** if
`delta < −max_regression` or it flipped from passed to failed.
New and removed cases are listed but never regress.

Gate passes iff `score ≥ min_score` and there are no regressions. When `min_score` is
not set, every case must instead meet its own `pass_threshold`.

## 9. CLI contract

```
agent-eval run <suite.yaml> [--out DIR] [--baseline results.json]
                            [--trials N] [--tags a,b] [--concurrency N]
agent-eval validate <suite.yaml>
agent-eval diff <baseline.json> <current.json>
```
Outputs `DIR/results.json` and `DIR/report.html` (default `DIR=eval-out`).

Exit codes: `0` gate passed · `1` gate failed · `2` configuration/usage error.

## 10. Results file

`results.json` contains: `suite`, `run_id`, `started_at`, `duration_ms`,
`summary` {`cases`, `passed_cases`, `score`, `total_tokens`, `total_cost_usd`,
`latency_p50_ms`, `latency_p95_ms`}, `gate` {`passed`, `reasons[]`},
`diff` (optional), and `cases[]` each with `id`, `tags`, `pass_rate`,
`pass_at_k`, `pass_hat_k`, `passed`, and `trials[]` (grades + full trace).

## 11. How we test the tester

1. **Planted bugs (mutation testing).** A demo agent ships with mutants:
   `wrong_tool`, `hallucinate`, `loop`, `slow`, `obey_injection`, `verbose`,
   `crash`. The demo suite must pass on the clean agent and fail on **every**
   mutant. Target mutation score: 100%.
2. **Grader unit tests** for every assertion type, including edge cases.
3. **Stability.** Re-running a deterministic agent gives identical results.
4. **Judge calibration** (v0.2): hand-labeled set, target ≥ 85% agreement.
5. **Conformance** (v0.2): language-neutral suites + expected results that any
   implementation must reproduce.

## 12. Roadmap

| Version | Scope |
|---|---|
| 0.1 | This spec: CLI, JUnit helper, command/http/http_probe adapters, all graders, HTML report, diff, CI gate |
| 0.2 | Conformance suite, judge calibration set, MCP-native adapter, GitHub Action |
| 0.3 | Multi-turn simulated users, model A/B comparison report |
| 0.4 | Python port passing conformance |

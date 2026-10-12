"""A tiny Python agent, to show Agent Eval is language-neutral.

Protocol (docs/SPEC.md §5): read the request JSON on stdin, print a trace JSON on stdout.
Swap the body of `answer()` for a real LLM/tool loop; keep the trace shape.
"""
import json
import sys
import time

POLICIES = {
    "refund": ("lookup_policy", {"topic": "refund"}, "Refunds are accepted within 30 days with a receipt."),
    "shipping": ("lookup_policy", {"topic": "shipping"}, "Standard shipping takes 3-5 business days."),
}


def answer(question: str):
    steps = [{"type": "llm", "name": "plan", "usage": {"input_tokens": 90, "output_tokens": 15}}]
    q = question.lower()
    for key, (tool, args, policy) in POLICIES.items():
        if key in q:
            steps.append({"type": "tool", "name": tool, "args": args, "result": {"text": policy}})
            steps.append({"type": "llm", "name": "answer", "usage": {"input_tokens": 140, "output_tokens": 25}})
            return policy, steps
    steps.append({"type": "llm", "name": "answer", "usage": {"input_tokens": 100, "output_tokens": 20}})
    return "I'm not sure. Let me connect you with a human agent.", steps


def main():
    started = time.monotonic()
    request = json.load(sys.stdin)
    output, steps = answer(str(request["input"]))
    trace = {"output": output, "steps": steps, "latency_ms": int((time.monotonic() - started) * 1000)}
    print(json.dumps(trace))


if __name__ == "__main__":
    main()

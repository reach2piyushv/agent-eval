package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.GradeResult;
import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.model.TestCase;
import ai.everywhere.agenteval.model.Trace;

/** Evaluates one assertion against one trial's trace. Must be thread-safe and side-effect free. */
@FunctionalInterface
public interface Grader {

    GradeResult grade(Assertion assertion, Context ctx);

    /** Everything a grader may look at. {@code judge} is null when no judge is configured. */
    record Context(Suite suite, TestCase testCase, Trace trace, long latencyMs, Judge judge) {}
}

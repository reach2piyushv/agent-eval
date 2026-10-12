package ai.everywhere.agenteval.grader;

/** A model that scores an agent output against a rubric. */
@FunctionalInterface
public interface Judge {

    Verdict judge(String prompt) throws Exception;

    /** @param score 0..1 */
    record Verdict(double score, String reason) {}
}

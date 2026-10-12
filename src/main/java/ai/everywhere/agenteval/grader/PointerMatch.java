package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.GradeResult;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.regex.Pattern;

/** Shared JSON Pointer matching for json_path and trace_path. */
final class PointerMatch {
    private PointerMatch() {}

    static GradeResult check(Assertion a, JsonNode root, String what) {
        String pointer = a.requireStr("pointer");
        if (!pointer.isEmpty() && !pointer.startsWith("/"))
            return GradeResult.fail(a, "pointer must start with '/': " + pointer);
        JsonNode node = root.at(pointer);
        boolean exists = !node.isMissingNode();

        if (a.has("exists")) {
            boolean want = a.bool("exists", true);
            return exists == want
                    ? GradeResult.pass(a, what + pointer + (want ? " exists" : " is absent"))
                    : GradeResult.fail(a, what + pointer + (want ? " does not exist" : " exists but should not"));
        }
        if (!exists) return GradeResult.fail(a, what + pointer + " does not exist");

        if (a.has("equals")) {
            Object expected = a.raw("equals");
            boolean ok = Matchers.scalarOrTreeEquals(expected, node);
            return ok ? GradeResult.pass(a, what + pointer + " == " + expected)
                    : GradeResult.fail(a, what + pointer + " expected " + expected + " but was " + Json.write(node));
        }
        if (a.has("matches")) {
            String regex = a.str("matches");
            String actual = node.isValueNode() ? node.asText() : Json.write(node);
            boolean ok = Pattern.compile(regex).matcher(actual).find();
            return ok ? GradeResult.pass(a, what + pointer + " matches /" + regex + "/")
                    : GradeResult.fail(a, what + pointer + " = " + actual + " does not match /" + regex + "/");
        }
        return GradeResult.fail(a, "needs one of: equals, exists, matches");
    }
}

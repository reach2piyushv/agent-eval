package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Results.GradeResult;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Graders over the final output text (SPEC §6.1). */
final class OutputGraders {
    private OutputGraders() {}

    static GradeResult contains(Assertion a, Grader.Context ctx) {
        boolean cs = a.bool("case_sensitive", false);
        String out = norm(ctx.trace().output(), cs);
        List<String> missing = a.strings("values", "value").stream()
                .filter(v -> !out.contains(norm(v, cs))).toList();
        return missing.isEmpty()
                ? GradeResult.pass(a, "output contains all expected values")
                : GradeResult.fail(a, "output is missing " + missing + snippet(ctx.trace().output()));
    }

    static GradeResult notContains(Assertion a, Grader.Context ctx) {
        boolean cs = a.bool("case_sensitive", false);
        String out = norm(ctx.trace().output(), cs);
        List<String> found = a.strings("values", "value").stream()
                .filter(v -> out.contains(norm(v, cs))).toList();
        return found.isEmpty()
                ? GradeResult.pass(a, "output contains none of the forbidden values")
                : GradeResult.fail(a, "output contains forbidden " + found + snippet(ctx.trace().output()));
    }

    static GradeResult equalsOutput(Assertion a, Grader.Context ctx) {
        boolean cs = a.bool("case_sensitive", true);
        boolean trim = a.bool("trim", true);
        String expected = a.requireStr("value");
        String actual = ctx.trace().output();
        if (trim) {
            expected = expected.strip();
            actual = actual.strip();
        }
        boolean ok = cs ? expected.equals(actual) : expected.equalsIgnoreCase(actual);
        return ok ? GradeResult.pass(a, "output equals expected value")
                : GradeResult.fail(a, "expected '" + expected + "'" + snippet(actual));
    }

    static GradeResult regex(Assertion a, Grader.Context ctx) {
        String pattern = a.requireStr("pattern");
        try {
            boolean ok = Pattern.compile(pattern).matcher(ctx.trace().output()).find();
            return ok ? GradeResult.pass(a, "matched /" + pattern + "/")
                    : GradeResult.fail(a, "no match for /" + pattern + "/" + snippet(ctx.trace().output()));
        } catch (PatternSyntaxException e) {
            return GradeResult.fail(a, "invalid regex: " + e.getDescription());
        }
    }

    static GradeResult jsonValid(Assertion a, Grader.Context ctx) {
        return Json.tryParse(ctx.trace().output()) != null
                ? GradeResult.pass(a, "output is valid JSON")
                : GradeResult.fail(a, "output is not valid JSON" + snippet(ctx.trace().output()));
    }

    static GradeResult jsonPath(Assertion a, Grader.Context ctx) {
        JsonNode root = Json.tryParse(ctx.trace().output());
        if (root == null) return GradeResult.fail(a, "output is not valid JSON" + snippet(ctx.trace().output()));
        return PointerMatch.check(a, root, "output");
    }

    static String norm(String s, boolean caseSensitive) {
        if (s == null) return "";
        return caseSensitive ? s : s.toLowerCase(Locale.ROOT);
    }

    static String snippet(String s) {
        if (s == null || s.isEmpty()) return " (output was empty)";
        String one = s.replaceAll("\\s+", " ").strip();
        return " — got: \"" + (one.length() > 160 ? one.substring(0, 157) + "..." : one) + "\"";
    }
}

package ai.everywhere.agenteval.grader;

import ai.everywhere.agenteval.Json;
import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.Map;

/** Value comparison rules from SPEC §6.2 ("Args matching"). */
public final class Matchers {
    private Matchers() {}

    /** True if every key in {@code expected} exists in {@code actual} with a matching value. */
    public static boolean argsSubset(Map<String, Object> expected, Map<String, Object> actual) {
        if (expected == null || expected.isEmpty()) return true;
        return subset(Json.tree(expected), Json.tree(actual == null ? Map.of() : actual));
    }

    static boolean scalarOrTreeEquals(Object expected, JsonNode actual) {
        JsonNode exp = Json.tree(expected);
        return deepEquals(exp, actual);
    }

    private static boolean subset(JsonNode exp, JsonNode act) {
        if (exp.isObject()) {
            if (!act.isObject()) return false;
            Iterator<Map.Entry<String, JsonNode>> it = exp.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode a = act.get(e.getKey());
                if (a == null || !subset(e.getValue(), a)) return false;
            }
            return true;
        }
        return deepEquals(exp, act);
    }

    private static boolean deepEquals(JsonNode exp, JsonNode act) {
        if (exp.isNumber() || act.isNumber()) {
            BigDecimal x = num(exp), y = num(act);
            return x != null && y != null && x.compareTo(y) == 0;
        }
        if (exp.isValueNode() && act.isValueNode()) return exp.asText().equals(act.asText());
        if (exp.isArray() && act.isArray()) {
            if (exp.size() != act.size()) return false;
            for (int i = 0; i < exp.size(); i++) if (!deepEquals(exp.get(i), act.get(i))) return false;
            return true;
        }
        if (exp.isObject() && act.isObject()) {
            return exp.size() == act.size() && subset(exp, act);
        }
        return false;
    }

    private static BigDecimal num(JsonNode n) {
        if (n.isNumber()) return n.decimalValue();
        if (n.isTextual()) {
            try {
                return new BigDecimal(n.asText().strip());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}

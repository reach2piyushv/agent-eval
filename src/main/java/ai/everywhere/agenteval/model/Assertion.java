package ai.everywhere.agenteval.model;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A typed check over a trace. Stored as {@code type} plus free-form params, exactly as written in YAML.
 */
public final class Assertion {
    private final String type;
    private final String id;
    private final double weight;
    private final Map<String, Object> params;

    public Assertion(String type, String id, double weight, Map<String, Object> params) {
        if (type == null || type.isBlank()) throw new IllegalArgumentException("assertion is missing 'type'");
        this.type = type;
        this.id = id;
        this.weight = weight;
        this.params = params == null ? Map.of() : Map.copyOf(params);
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static Assertion fromMap(Map<String, Object> raw) {
        Map<String, Object> p = new LinkedHashMap<>(raw);
        Object type = p.remove("type");
        Object id = p.remove("id");
        Object w = p.remove("weight");
        double weight = w == null ? 1.0 : ((Number) w).doubleValue();
        // Map.copyOf rejects null values; strip them.
        p.values().removeIf(v -> v == null);
        return new Assertion(type == null ? null : type.toString(), id == null ? null : id.toString(), weight, p);
    }

    public static Assertion of(String type, Object... kv) {
        Map<String, Object> p = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) p.put((String) kv[i], kv[i + 1]);
        return new Assertion(type, null, 1.0, p);
    }

    public String getType() { return type; }
    public String getId() { return id; }
    public double getWeight() { return weight; }

    @JsonAnyGetter
    public Map<String, Object> getParams() { return params; }

    @JsonIgnore
    public String label() {
        return id != null ? id : type;
    }

    // ---- typed param access -------------------------------------------------

    public boolean has(String key) { return params.containsKey(key); }

    public Object raw(String key) { return params.get(key); }

    public String str(String key) {
        Object v = params.get(key);
        return v == null ? null : v.toString();
    }

    public String requireStr(String key) {
        String v = str(key);
        if (v == null) throw new IllegalArgumentException(type + ": missing required param '" + key + "'");
        return v;
    }

    public boolean bool(String key, boolean dflt) {
        Object v = params.get(key);
        return v == null ? dflt : Boolean.parseBoolean(v.toString());
    }

    public Double num(String key) {
        Object v = params.get(key);
        if (v == null) return null;
        if (v instanceof Number n) return n.doubleValue();
        try {
            return Double.parseDouble(v.toString());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(type + ": param '" + key + "' must be a number, got " + v);
        }
    }

    public double requireNum(String key) {
        Double v = num(key);
        if (v == null) throw new IllegalArgumentException(type + ": missing required param '" + key + "'");
        return v;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> map(String key) {
        Object v = params.get(key);
        if (v == null) return null;
        if (v instanceof Map<?, ?> m) return (Map<String, Object>) m;
        throw new IllegalArgumentException(type + ": param '" + key + "' must be a map");
    }

    /** Returns {@code values} as a list, or {@code value} wrapped as a single-element list. */
    public List<String> strings(String listKey, String singleKey) {
        Object v = params.get(listKey);
        if (v instanceof List<?> l) return l.stream().map(String::valueOf).toList();
        String s = str(singleKey);
        if (s != null) return List.of(s);
        throw new IllegalArgumentException(type + ": needs '" + singleKey + "' or '" + listKey + "'");
    }

    @Override
    public String toString() {
        return type + params;
    }
}

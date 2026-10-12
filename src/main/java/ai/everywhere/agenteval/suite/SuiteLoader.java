package ai.everywhere.agenteval.suite;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.grader.GraderRegistry;
import ai.everywhere.agenteval.model.Assertion;
import ai.everywhere.agenteval.model.Suite;
import ai.everywhere.agenteval.model.TestCase;
import com.fasterxml.jackson.databind.JsonMappingException;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Loads and validates suite YAML (SPEC §4). */
public final class SuiteLoader {
    private static final Pattern VAR = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)(?::-([^}]*))?}");

    private final Function<String, String> env;

    public SuiteLoader() {
        this(System::getenv);
    }

    public SuiteLoader(Function<String, String> env) {
        this.env = env;
    }

    public Suite load(Path path) {
        return parse(read(path), path.toString(), false);
    }

    /** Loads a suite whose agent is supplied in code (JUnit / embedding): 'agent' block optional. */
    public Suite loadProgrammatic(Path path) {
        return parse(read(path), path.toString(), true);
    }

    private static String read(Path path) {
        try {
            return Files.readString(path);
        } catch (IOException e) {
            throw new SuiteException("cannot read suite " + path + ": " + e.getMessage(), e);
        }
    }

    public Suite parse(String yamlText, String source) {
        return parse(yamlText, source, false);
    }

    public Suite parse(String yamlText, String source, boolean programmaticAgent) {
        String text = interpolate(yamlText);
        Object raw;
        try {
            raw = new Yaml(new SafeConstructor(new LoaderOptions())).load(text);
        } catch (RuntimeException e) {
            throw new SuiteException(source + ": invalid YAML: " + e.getMessage(), e);
        }
        if (!(raw instanceof Map<?, ?>)) throw new SuiteException(source + ": suite must be a YAML mapping");
        Suite suite;
        try {
            suite = Json.STRICT.convertValue(raw, Suite.class);
        } catch (IllegalArgumentException e) {
            throw new SuiteException(source + ": " + friendly(e), e);
        }
        List<String> problems = validate(suite, programmaticAgent);
        if (!problems.isEmpty()) throw new SuiteException(source + ":\n  - " + String.join("\n  - ", problems));
        return suite;
    }

    /** Replaces ${VAR} and ${VAR:-default}. Unset variables without a default become empty strings. */
    public String interpolate(String text) {
        Matcher m = VAR.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String val = env.apply(m.group(1));
            if (val == null || val.isEmpty()) val = m.group(2) != null ? m.group(2) : "";
            m.appendReplacement(sb, Matcher.quoteReplacement(val));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /**
     * Semantic validation. {@code programmaticAgent} skips the agent check (JUnit / embedded use).
     */
    public static List<String> validate(Suite s, boolean programmaticAgent) {
        List<String> p = new ArrayList<>();
        if (s.name() == null || s.name().isBlank()) p.add("'name' is required");
        if (!programmaticAgent) {
            if (s.agent() == null || s.agent().type() == null) p.add("'agent.type' is required");
            else {
                switch (s.agent().type()) {
                    case "command" -> {
                        if (s.agent().command() == null || s.agent().command().isEmpty())
                            p.add("agent.type=command needs 'agent.command' (list)");
                    }
                    case "http" -> {
                        if (s.agent().url() == null) p.add("agent.type=http needs 'agent.url'");
                    }
                    case "http_probe" -> {
                        if (s.agent().baseUrl() == null) p.add("agent.type=http_probe needs 'agent.base_url'");
                    }
                    default -> p.add("unknown agent.type '" + s.agent().type() + "' (command | http | http_probe)");
                }
            }
        }
        if (s.cases().isEmpty()) p.add("suite has no cases");
        Set<String> ids = new HashSet<>();
        boolean needsJudge = false, needsPricing = false;
        for (TestCase c : s.cases()) {
            if (!ids.add(c.id())) p.add("duplicate case id '" + c.id() + "'");
            if (c.trials() != null && c.trials() < 1) p.add(c.id() + ": trials must be >= 1");
            if (c.passThreshold() != null && (c.passThreshold() < 0 || c.passThreshold() > 1))
                p.add(c.id() + ": pass_threshold must be within 0..1");
            if (c.assertions().isEmpty()) p.add(c.id() + ": has no assertions");
            for (Assertion a : c.assertions()) {
                if (!GraderRegistry.KNOWN_TYPES.contains(a.getType()))
                    p.add(c.id() + ": unknown assertion type '" + a.getType() + "'");
                if ("llm_judge".equals(a.getType())) needsJudge = true;
                if ("max_cost_usd".equals(a.getType())) needsPricing = true;
            }
        }
        if (needsJudge && (s.judge() == null || s.judge().model() == null || s.judge().model().isBlank()))
            p.add("llm_judge assertions need 'judge.model' (e.g. model: ${AGENT_EVAL_JUDGE_MODEL})");
        if (needsPricing && s.pricing() == null) p.add("max_cost_usd assertions need a 'pricing' block");
        return p;
    }

    private static String friendly(IllegalArgumentException e) {
        Throwable c = e.getCause();
        if (c instanceof JsonMappingException jme) {
            String msg = jme.getOriginalMessage();
            String path = jme.getPath().stream()
                    .map(r -> r.getFieldName() != null ? "." + r.getFieldName() : "[" + r.getIndex() + "]")
                    .reduce("", String::concat).replaceFirst("^\\.", "");
            if (msg.startsWith("Unrecognized field")) {
                return "unknown key at '" + path + "' (check spelling)";
            }
            return (path.isEmpty() ? "" : "at '" + path + "': ") + msg;
        }
        return e.getMessage();
    }

    public static class SuiteException extends RuntimeException {
        public SuiteException(String msg) { super(msg); }
        public SuiteException(String msg, Throwable cause) { super(msg, cause); }
    }
}

package ai.everywhere.agenteval.adapter;

import ai.everywhere.agenteval.Json;
import ai.everywhere.agenteval.model.Suite.AgentConfig;
import ai.everywhere.agenteval.model.Trace;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Runs the agent as a process: request JSON on stdin, trace JSON on stdout (SPEC §5.3). */
public final class CommandAdapter implements AgentAdapter {
    private final List<String> command;
    private final File workingDir;
    private final Map<String, String> env;
    private final long timeoutMs;

    public CommandAdapter(List<String> command, File workingDir, Map<String, String> env, long timeoutMs) {
        this.command = List.copyOf(command);
        this.workingDir = workingDir;
        this.env = env == null ? Map.of() : env;
        this.timeoutMs = timeoutMs;
    }

    public static CommandAdapter from(AgentConfig cfg, File suiteDir) {
        File wd = suiteDir;
        if (cfg.workingDir() != null) {
            File f = new File(cfg.workingDir());
            wd = f.isAbsolute() ? f : new File(suiteDir, cfg.workingDir());
        }
        return new CommandAdapter(cfg.command(), wd, cfg.env(), cfg.timeout());
    }

    @Override
    public Trace run(AgentRequest request) throws Exception {
        ProcessBuilder pb = new ProcessBuilder(command);
        if (workingDir != null) pb.directory(workingDir);
        pb.environment().putAll(env);
        pb.environment().put("AGENT_EVAL_CASE_ID", request.caseId());
        pb.environment().put("AGENT_EVAL_TRIAL", String.valueOf(request.trial()));
        Process p = pb.start();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread outPump = Thread.ofVirtual().start(() -> pump(p.getInputStream(), out));
        Thread errPump = Thread.ofVirtual().start(() -> pump(p.getErrorStream(), err));

        try (OutputStream stdin = p.getOutputStream()) {
            stdin.write(Json.write(request).getBytes(StandardCharsets.UTF_8));
        } catch (java.io.IOException ignored) {
            // agent may not read stdin; that's allowed
        }

        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            return Trace.ofError("timeout after " + timeoutMs + " ms", timeoutMs);
        }
        outPump.join(2000);
        errPump.join(2000);
        String stdout = out.toString(StandardCharsets.UTF_8);
        Trace trace = TraceParser.parse(stdout);
        if (p.exitValue() != 0) {
            String stderr = err.toString(StandardCharsets.UTF_8).replaceAll("\\s+", " ").strip();
            String tail = stderr.length() > 500 ? stderr.substring(stderr.length() - 500) : stderr;
            return trace.withError("exit code " + p.exitValue() + (tail.isEmpty() ? "" : ": " + tail));
        }
        return trace;
    }

    private static void pump(InputStream in, ByteArrayOutputStream sink) {
        try (in) {
            in.transferTo(sink);
        } catch (java.io.IOException ignored) {
            // process killed
        }
    }

    @Override
    public String describe() {
        return "command: " + String.join(" ", command);
    }
}

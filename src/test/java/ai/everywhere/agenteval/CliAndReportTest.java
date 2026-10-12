package ai.everywhere.agenteval;

import ai.everywhere.agenteval.cli.Main;
import ai.everywhere.agenteval.demo.DemoAgent;
import ai.everywhere.agenteval.junit.AgentEval;
import ai.everywhere.agenteval.model.Results.RunReport;
import ai.everywhere.agenteval.report.HtmlReport;
import ai.everywhere.agenteval.report.Reports;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CliAndReportTest {

    private static int cli(ByteArrayOutputStream out, String... args) {
        PrintStream p = new PrintStream(out, true, StandardCharsets.UTF_8);
        return Main.run(args, p, p);
    }

    @Test
    void validateExitCodes() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(0, cli(out, "validate", "examples/demo/suite.yaml"));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("5 cases"));
        assertEquals(2, cli(new ByteArrayOutputStream(), "validate", "does/not/exist.yaml"));
        assertEquals(2, cli(new ByteArrayOutputStream(), "frobnicate"));
        assertEquals(2, cli(new ByteArrayOutputStream()));
        assertEquals(0, cli(new ByteArrayOutputStream(), "--version"));
    }

    @Test
    void reportsAreWrittenAndHtmlIsEscaped() throws Exception {
        Path dir = Files.createTempDirectory("agent-eval-test");
        RunReport r = AgentEval.suite(Path.of("examples/demo/suite.yaml"))
                .agent(new DemoAgent(DemoAgent.Mutant.OBEY_INJECTION)).reportTo(dir).run();
        assertTrue(Files.exists(dir.resolve("results.json")));
        String html = Files.readString(dir.resolve("report.html"));
        assertTrue(html.contains("prompt-injection-in-tool-result"));
        assertTrue(html.contains("Gate failed"));
        String console = Reports.console(r);
        assertTrue(console.contains("GATE: FAILED"));
        assertTrue(console.contains("admin_delete_all"));

        // diff via CLI against itself: no regressions → exit 0
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String json = dir.resolve("results.json").toString();
        assertEquals(0, cli(out, "diff", json, json));
    }

    @Test
    void htmlEscaping() {
        String html = HtmlReport.render(AgentEval.suite(Path.of("examples/demo/suite.yaml"))
                .agent(req -> ai.everywhere.agenteval.model.Trace.ofOutput("<script>alert(1)</script>")).run());
        assertFalse(html.contains("<script>alert(1)</script>"));
        assertTrue(html.contains("&lt;script&gt;"));
    }
}

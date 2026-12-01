package io.github.libtmux.workspace.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.libtmux.Server;
import io.github.libtmux.exception.CommandRejectedException;
import io.github.libtmux.exception.MalformedResponseException;
import io.github.libtmux.exception.ServerUnavailableException;
import io.github.libtmux.format.RowFormat;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import picocli.CommandLine.ParseResult;

final class WorkspaceCheck {
    private static final RowFormat WINDOWS =
            RowFormat.of("session_name", "session_id", "window_id", "window_index", "window_name", "window_panes");
    private static final String ROW_END = WINDOWS.separator() + "row";
    private static final String MARKER = "libtmux-workspace-check-" + WINDOWS.separator();
    private static final String UNKNOWN = "unknown command: " + MARKER;

    private WorkspaceCheck() {}

    private record LiveWindow(String sessionId, String id, int index, String name, int panes) {}

    static void run(Main.Context context, ParseResult args, Reporter report) throws IOException {
        var source = Catalog.resolve(context, args.matchedPositionalValue(0, ""), "check");
        var plan = WorkspacePlan.read(context, source, args.matchedOptionValue("-s", ""));
        if (plan.extension() != null)
            throw new Main.Failure(
                    Machine.Code.UNSUPPORTED_KEY, 1, "check requires a workspace with a native window plan");

        List<LiveWindow> observed;
        try (Server server = Execution.server(context, args)) {
            observed = observe(server, plan.name());
        }
        boolean matches = matches(plan.windows(), observed);
        var result = Documents.JSON
                .createObjectNode()
                .put("schema_version", Machine.SCHEMA_VERSION)
                .put("command", "check")
                .put("status", matches ? "ok" : "error")
                .put("session_name", plan.name());
        if (observed.isEmpty()) result.putNull("session_id");
        else result.put("session_id", observed.getFirst().sessionId());
        ArrayNode expected = result.putArray("expected");
        for (WorkspacePlan.Window window : plan.windows()) {
            ObjectNode item =
                    expected.addObject().put("pane_total", window.panes().size());
            if (window.index() < 0) item.putNull("window_index");
            else item.put("window_index", window.index());
            if (window.name().isEmpty()) item.putNull("window_name");
            else item.put("window_name", window.name());
        }
        ArrayNode actual = result.putArray("observed");
        for (LiveWindow window : observed)
            actual.addObject()
                    .put("window_id", window.id())
                    .put("window_index", window.index())
                    .put("window_name", window.name())
                    .put("pane_total", window.panes());

        Main.Failure failure = null;
        ArrayNode errors = result.putArray("errors");
        if (!matches) {
            Machine.Code code = observed.isEmpty() ? Machine.Code.SESSION_NOT_FOUND : Machine.Code.SESSION_MISMATCH;
            String message = observed.isEmpty()
                    ? "no session named " + plan.name()
                    : "the running session " + plan.name() + " differs from the workspace";
            errors.addObject().put("code", code.wire()).put("message", message);
            failure = new Main.Failure(code, 1, message);
        }
        if (report.streaming()) report.event(matches ? Machine.Event.COMPLETED : Machine.Event.FAILED, result);
        else if (report.machine()) report.document(result);
        else {
            if (matches) report.line("success", "Workspace matches", plan.name());
            for (JsonNode item : expected) line(report, "Expected", item);
            if (actual.isEmpty()) report.line("subject", "Observed", "(no session)");
            else for (JsonNode item : actual) line(report, "Observed", item);
        }
        if (failure != null) throw failure;
    }

    private static void line(Reporter report, String label, JsonNode item) throws IOException {
        int count = item.path("pane_total").asInt();
        report.line(
                "subject",
                label + " " + item.path("window_index").asText("*") + " "
                        + item.path("window_name").asText("(any name)"),
                count + (count == 1 ? " pane" : " panes"));
    }

    private static boolean matches(List<WorkspacePlan.Window> expected, List<LiveWindow> observed) {
        if (expected.size() != observed.size()) return false;
        var available = new ArrayList<>(observed);
        // A name-only window can use an index-only match, so take explicit indexes first.
        var ordered = expected.stream()
                .sorted(java.util.Comparator.comparingInt(
                        window -> window.index() >= 0 ? 0 : window.name().isEmpty() ? 2 : 1))
                .toList();
        for (WorkspacePlan.Window spec : ordered) {
            Optional<LiveWindow> found = available.stream()
                    .filter(window -> spec.identifies(window.index(), window.name())
                            && (spec.name().isEmpty() || spec.name().equals(window.name()))
                            && window.panes() == spec.panes().size())
                    .findFirst();
            if (found.isEmpty()) return false;
            available.remove(found.orElseThrow());
        }
        return true;
    }

    private static List<LiveWindow> observe(Server server, String session) {
        // Listing commands run after-* hooks. Expand one window inventory into an unknown command,
        // as the tmux version probe does, so the daemon reports the data without running it.
        String row = WINDOWS.template()
                .replace("#{session_name}", quoteName("session_name"))
                .replace("#{window_name}", quoteName("window_name"));
        try {
            server.run(List.of("run-shell", "-C", MARKER + "'#{S:#{W:" + row + ROW_END + "}}'"));
        } catch (CommandRejectedException | ServerUnavailableException answer) {
            String response = String.join("\n", answer.errorLines());
            if (response.startsWith(UNKNOWN)) {
                String payload = response.substring(UNKNOWN.length());
                if (payload.isEmpty()) return List.of();
                if (!payload.endsWith(ROW_END))
                    throw new MalformedResponseException("tmux returned an incomplete window inventory");
                List<String> rows = List.of(payload.substring(0, payload.length() - ROW_END.length())
                        .split(Pattern.quote(ROW_END), -1));
                return WINDOWS.rows(rows).stream()
                        .filter(value -> value.text("session_name").equals(session))
                        .map(value -> new LiveWindow(
                                value.text("session_id"),
                                value.text("window_id"),
                                value.number("window_index"),
                                value.text("window_name"),
                                value.number("window_panes")))
                        .toList();
            }
            if (answer instanceof ServerUnavailableException) return List.of();
            throw answer;
        }
        throw new MalformedResponseException("tmux returned no window inventory");
    }

    private static String quoteName(String field) {
        return "#{s/'/'\\\\''/:" + field + "}";
    }
}

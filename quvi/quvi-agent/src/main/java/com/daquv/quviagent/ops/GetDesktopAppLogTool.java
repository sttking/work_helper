package com.daquv.quviagent.ops;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.regex.PatternSyntaxException;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.nativeapp.NativeLinks;
import com.daquv.quviagent.ops.log.LogCommandInterpreter;
import com.daquv.quviagent.ops.log.LogSecretMasker;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * 그 턴을 연 사람의 데스크톱 앱 로그를 읽는다. 역할을 묻지 않는 대신 남의 것을 가리킬 인자가 없다 — System Admin 도 남의 PC 는 읽지
 * 못한다.
 */
public final class GetDesktopAppLogTool implements ToolHandler {

    public static final String NAME = "GetDesktopAppLog";

    private final DesktopLogs logs;
    private final NativeLinks links;
    private final Supplier<String> newest;
    private final String person;
    private final IntSupplier budgetChars;

    /** @param newest the version installed apps update to, null when there is none or it cannot be read */
    public GetDesktopAppLogTool(DesktopLogs logs, NativeLinks links, Supplier<String> newest, String person, IntSupplier budgetChars) {
        this.logs = logs;
        this.links = links;
        this.newest = newest;
        this.person = person;
        this.budgetChars = budgetChars;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("command", Map.of("type", "string", "description",
                "Filter over the lines, oldest first — not a shell. The same commands as the server log tool: cat, "
                        + "head, tail, tac, grep, sed, sort, uniq, cut, wc, chained with |. Omit for the last 500 lines"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        return ToolDefinition.builder().name(NAME)
                .description("Reads the log of the desktop app of the person who asked — their own PCs only, "
                        + "read-only. Use it when a command that runs through their PC expired or failed, or the app "
                        + "quit or lost its connection, or is not on the newest version. A line reads `UTC-time LEVEL [device] message`. Lines starting "
                        + "`server:` are what this server saw (app linked, app unlinked and why); the others the app "
                        + "wrote on the PC (start and quit, crashes, a previous run that ended without quitting, the "
                        + "link, calls received, decided and finished). The app uploads while it is running and signed "
                        + "in, so what it wrote just before a crash arrives only after it is opened again: with no "
                        + "lines after an unlink, ask the person to open the app. linkedDevices are the apps linked "
                        + "now, with the version each runs; newestVersion is the one this server gives them. Lines with "
                        + "`[updates]` say when a newer version was received, what keeps it from being installed and for "
                        + "how long, and when the app restarted into it; an app older than 0.5.1 writes none, so its reason "
                        + "is not known. heldEvents 0 means nothing was ever received (an app too old to upload, or never "
                        + "linked), not that all is well. A value that looks like a secret comes back as ***")
                .parameters(schema).build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null) {
            return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, NAME + " is read by the person whose app it is");
        }
        List<String> held = LogSecretMasker.mask(logs.lines(person));
        List<String> result;
        try {
            result = LogCommandInterpreter.run(held, OpsArguments.text(arguments, "command"));
        } catch (PatternSyntaxException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Invalid regular expression: " + e.getDescription());
        } catch (IllegalArgumentException | OpsArguments.Rejected e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        } catch (StackOverflowError e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Pattern is too deep for these lines — use a simpler pattern");
        }
        QuringLogs.Tail tail = QuringLogs.newestWithin(result, Math.max(1_024, budgetChars.getAsInt()));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("linkedDevices", links.devicesAnywhere(person).stream()
                .map(d -> Map.of("device", d.device(), "version", d.version(), "since", d.since().toString())).toList());
        String version = newest.get();
        if (version != null) {
            data.put("newestVersion", version);
        }
        data.put("heldEvents", held.size());
        data.put("lineCount", result.size());
        data.put("truncated", tail.omittedLines() > 0 || tail.lineCut());
        if (tail.omittedLines() > 0) {
            data.put("omittedLines", tail.omittedLines());
        }
        data.put("output", tail.text());
        return ToolResponse.success(data);
    }
}

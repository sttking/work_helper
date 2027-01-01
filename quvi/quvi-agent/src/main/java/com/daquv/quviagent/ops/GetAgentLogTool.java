package com.daquv.quviagent.ops;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.ops.log.LogSources;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;

/**
 * quvi-data 의 {@code GetLog} 가 quvi-data 와 web_quvi 의 로그를 읽듯 quring 의 로그를 읽는다 — 소스 이름·한 줄 한 이벤트·명령으로 거르기·
 * 비밀값 마스킹이 같다. quvi-data 의 ring 은 quring 의 줄을 갖지 않는다.
 */
public final class GetAgentLogTool implements ToolHandler {

    public static final String NAME = "GetAgentLog";

    private final QuringLogs logs;
    private final String person;
    private final Predicate<String> systemAdmin;
    private final IntSupplier budgetChars;

    /**
     * @param person      그 턴을 연 계정 — null 이면 거절한다
     * @param budgetChars 읽는 모델 창의 몫(글자) — output 이 이를 넘으면 가장 최근 줄을 남기고 앞을 자른다
     */
    public GetAgentLogTool(QuringLogs logs, String person, Predicate<String> systemAdmin, IntSupplier budgetChars) {
        this.logs = logs;
        this.person = person;
        this.systemAdmin = systemAdmin;
        this.budgetChars = budgetChars;
    }

    public static ToolDefinition definition() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("sourceName", Map.of("type", "string", "enum", LogSources.ALL, "description",
                "agent: the conversation server — turns, tool and MCP server calls, sign-in and issuing. "
                        + "web: the web door browsers talk to — its proxy to agent. The data agent's own "
                        + "log is not here: read it with GetLog, the data agent's tool"));
        properties.put("command", Map.of("type", "string", "description",
                "Filter over the source's lines, oldest first — not a shell: no files, redirection, variables or "
                        + "substitution. Commands, chained with |: cat [-n]; head and tail [-n N] (tail -n +K starts at "
                        + "line K); tac; grep [-i -v -E -F -w -x -c -o -n -m N -A N -B N -C N -e PATTERN] (a Java regex; a "
                        + "bare \\| also alternates); sed with one script: -n 'A,Bp', -n '$p', -n '/re/p', 'A,Bd', "
                        + "'/re/d' or 's/re/repl/[gip]'; sort [-r -n -u -f -k F[,G] -t SEP]; uniq [-c -d -u -i]; cut (-d SEP "
                        + "-f LIST | -c LIST) [-s]; wc [-l -w -m -c]. Anything else is rejected with the list of what is "
                        + "available. A run that exceeds a few seconds is cut. E.g. \"grep 'TURN FAILED' | tail -n 20\", "
                        + "\"grep -o 'kind=[^ ]*' | sort | uniq -c\". Omit for the last 500 lines"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("sourceName"));
        schema.put("properties", properties);
        return ToolDefinition.builder().name(NAME)
                .description("Reads this server's recent log lines through a filter command — read-only, for a System "
                        + "Admin. Each line is one log event; an exception continues below it (root cause first, a few "
                        + "frames each, then the wrapping ones, cut at 4000 characters), so grep, head, tail and wc work on "
                        + "whole events. A line reads `time LEVEL [thread] [workflowId] logger - message`; the bracket "
                        + "holds the turn's workflowId on lines a turn wrote, so grep the id to gather one turn; on web lines "
                        + "it holds the request's ID, the error ID a person sees when the door itself fails. Only a "
                        + "bounded number of recent events per source are kept in memory, cleared on restart, and only on "
                        + "the instance that answered (named in instance) — where several run, the others' events "
                        + "are not here. heldEvents is how many events the source holds now, whatever the command "
                        + "matched: 0 means there is nothing to read (a restart cleared it, or for web this "
                        + "deployment does not push the door's lines), not that nothing matched — say so instead of "
                        + "reporting all is well. A turn that failed, or ended with the answer that no model is "
                        + "registered, is one event starting with TURN FAILED (workflow, session, user, kind = "
                        + "crash|llm|loop|no-model, cause = the root cause): grep 'TURN FAILED' finds them. The "
                        + "move at start is there too: [conversation-import] lines. Output is capped "
                        + "to a share of your model window; beyond it the newest lines are kept with truncated=true and "
                        + "omittedLines counting the oldest lines left out — read those with head -n or sed -n 'A,Bp', or "
                        + "narrow with grep. Prompt, answer and tool result bodies are never logged — a turn's record is "
                        + "ListAgentWorkflows and GetAgentWorkflowTrace. A value that looks like a secret (a token, "
                        + "password, key or credential) in a line comes back as ***. The history that outlives a restart "
                        + "is the turn record, not this ring")
                .parameters(schema).build();
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        if (person == null || !systemAdmin.test(person)) {
            return OpsArguments.refused(NAME);
        }
        try {
            String source = OpsArguments.text(arguments, "sourceName");
            if (source == null) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "sourceName is required");
            }
            QuringLogs.Read read = logs.read(source, OpsArguments.text(arguments, "command"),
                    Math.max(1_024, budgetChars.getAsInt()));
            if (read.error() != null) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, read.error());
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("sourceName", read.sourceName());
            data.put("instance", read.instance());
            data.put("heldEvents", read.heldEvents());
            data.put("lineCount", read.lineCount());
            data.put("truncated", read.truncated());
            if (read.truncated()) {
                data.put("omittedLines", read.omittedLines());
            }
            data.put("output", read.output());
            return ToolResponse.success(data);
        } catch (OpsArguments.Rejected e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }
}

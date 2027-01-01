package com.daquv.quviagent.ops;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.WorkflowRecords;

/**
 * quvi-data 의 {@code GetWorkflowTrace} 가 quvi-data 의 턴 하나를 열듯 quring 의 턴 하나를 연다 — 좌표만 주고(누가·언제·어떻게 끝났나),
 * 단계 목록과 실패, 그리고 로그 ring 이 아직 쥐고 있는 그 턴의 줄(원인 글)을 곁들인다. 본문은 싣지 않는다.
 */
public final class GetAgentWorkflowTraceTool implements ToolHandler {

    public static final String NAME = "GetAgentWorkflowTrace";

    // 한 턴의 줄을 이만큼까지, 줄마다 이만큼에서 자른다 — 응답이 창을 넘지 않게. 더 읽으려면 GetAgentLog 에 workflowId 로 grep 한다.
    static final int EVENTS_MAX = 30;
    static final int EVENT_CUT = 1_200;

    private final WorkflowRecords records;
    private final QuringLogs logs;
    private final String person;
    private final ZoneId zone;
    private final Predicate<String> systemAdmin;
    private final IntSupplier budgetChars;

    public GetAgentWorkflowTraceTool(WorkflowRecords records, QuringLogs logs, String person, ZoneId zone,
                                      Predicate<String> systemAdmin, IntSupplier budgetChars) {
        this.records = records;
        this.logs = logs;
        this.person = person;
        this.zone = zone;
        this.systemAdmin = systemAdmin;
        this.budgetChars = budgetChars;
    }

    public static ToolDefinition definition() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("workflowId", Map.of("type", "string", "description",
                "workflowId from ListAgentWorkflows, a TURN FAILED log line, the error ID a failed turn showed the person, "
                        + "your message, or a previous response's subRuns or parentWorkflowId"));
        p.put("offset", Map.of("type", "integer", "default", 0, "minimum", 0, "description",
                "The previous response's nextOffset, other arguments unchanged, to read the rest of a cut body"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of("workflowId"));
        schema.put("properties", p);
        return ToolDefinition.builder().name(NAME)
                .description("Opens one of this agent's Workflows (one turn): when it ran, for whom, how it ended and where it went "
                        + "wrong. Read-only, for a System Admin, any conversation of this deployment. The data agent's Workflows "
                        + "are opened with GetWorkflowTrace, not this. Returns the run: workflowId, sessionId, userId, "
                        + "workflowType (AGENT, or POSTED for a message left without calling the agent), startedAt and "
                        + "endedAt (in this conversation's time zone), status (running, completed, interrupted, failed, "
                        + "error), interruptedReason, failureKind (crash, llm, loop, no-model — the same kinds as the "
                        + "TURN FAILED log event; a no-model turn is status completed), triggerId, ownerInstance; "
                        + "parentWorkflowId when this is a sub-run; subRuns: the turns this one started "
                        + "(workflowId, status, times); index: every step in start order — nodeId, seq, name (llmCall, "
                        + "toolCall, failure, question, confirmation, …; compactionCall is the model call that summarized the "
                        + "conversation and followUpsCall the one that wrote the follow-up questions after the turn), "
                        + "status, times, and for a model call the model, "
                        + "tokenUsage and callFailure; failures: the failure lines the person saw — side (llm, mcp, "
                        + "turn), source, reason, status; and logEvents: the log lines that carry this workflowId, "
                        + "oldest first, up to 30 — the TURN FAILED event with its root cause among them, while the ring "
                        + "still holds it. logEvents empty with ringHeldEvents 0 means the ring was cleared (a restart) or "
                        + "belongs to another instance, not that nothing happened — say so. No question, prompt, answer "
                        + "or tool result body is here. An id that is not a turn of this agent is answered as not found, not as "
                        + "an error of yours — it may belong to the data agent: try GetWorkflowTrace. A body over 12000 "
                        + "characters comes cut as bodyText (raw JSON text, cut mid-way) with totalChars and nextOffset.")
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
            String id = OpsArguments.text(arguments, "workflowId");
            if (id == null) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "workflowId is required");
            }
            int offset = OpsArguments.number(arguments, "offset", 0, 0, Integer.MAX_VALUE);
            Optional<WorkflowRecords.Row> found = records.find(id);
            if (found.isEmpty()) {
                return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "workflowId `" + id + "` is not a Workflow of "
                        + "this agent — it may be the data agent's: try GetWorkflowTrace");
            }
            return OpsArguments.window("trace", offset, budgetChars.getAsInt(), trace(found.get()));
        } catch (OpsArguments.Rejected e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }

    private Map<String, Object> trace(WorkflowRecords.Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workflowId", r.workflowId());
        m.put("sessionId", r.sessionId());
        m.put("userId", r.userId());
        m.put("workflowType", r.type());
        m.put("startedAt", at(r.startedAt()));
        m.put("endedAt", r.endedAt() == null ? null : at(r.endedAt()));
        m.put("status", r.status());
        if (r.interruptedReason() != null) {
            m.put("interruptedReason", r.interruptedReason());
        }
        if (r.failureCategory() != null) {
            m.put("failureKind", r.failureCategory());
        }
        if (r.triggerId() != null) {
            m.put("triggerId", r.triggerId());
        }
        if (r.ownerInstance() != null) {
            m.put("ownerInstance", r.ownerInstance());
        }
        if (r.parentWorkflowId() != null) {
            m.put("parentWorkflowId", r.parentWorkflowId());
        }
        List<Map<String, Object>> subRuns = new ArrayList<>();
        records.children(r.workflowId()).forEach(c -> {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("workflowId", c.workflowId());
            s.put("status", c.status());
            s.put("startedAt", at(c.startedAt()));
            s.put("endedAt", c.endedAt() == null ? null : at(c.endedAt()));
            subRuns.add(s);
        });
        m.put("subRuns", subRuns);
        List<Map<String, Object>> index = new ArrayList<>();
        for (WorkflowRecords.Step step : records.steps(r.workflowId())) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("nodeId", step.nodeId());
            s.put("seq", step.seq());
            s.put("name", step.name());
            s.put("status", step.status());
            s.put("startedAt", at(step.startedAt()));
            s.put("endedAt", step.endedAt() == null ? null : at(step.endedAt()));
            if (step.model() != null || step.totalTokens() != null) {
                s.put("model", step.model());
                Map<String, Object> usage = new LinkedHashMap<>();
                usage.put("input", step.inputTokens());
                usage.put("output", step.outputTokens());
                usage.put("total", step.totalTokens());
                s.put("tokenUsage", usage);
            }
            if (step.callFailure() != null) {
                s.put("callFailure", step.callFailure());
            }
            index.add(s);
        }
        m.put("index", index);
        List<Map<String, Object>> failures = new ArrayList<>();
        for (WorkflowRecords.Failure f : records.failures(r.workflowId())) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("side", f.side());
            s.put("source", f.source());
            s.put("reason", f.reason());
            if (f.status() != null) {
                s.put("status", f.status());
            }
            failures.add(s);
        }
        m.put("failures", failures);
        m.put("logEvents", logs.eventsOf(r.workflowId(), EVENTS_MAX, EVENT_CUT));
        m.put("ringHeldEvents", logs.held());
        return m;
    }

    private String at(LocalDateTime utc) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(utc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone));
    }
}

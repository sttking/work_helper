package com.daquv.quviagent.ops;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.function.Predicate;

import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.store.WorkflowRecords;

/**
 * quvi-data 의 {@code ListWorkflows} 가 quvi-data 의 턴을 찾듯 quring 의 턴을 {@code quring_workflow} 에서 찾는다 — 시간·사람·상태·
 * 실패 여부로, 최근 것부터. 질문·답 본문은 싣지 않는다. 재시작을 넘는 이력은 이 기록이 가진다.
 */
public final class ListAgentWorkflowsTool implements ToolHandler {

    public static final String NAME = "ListAgentWorkflows";

    static final String WORKFLOWS = "workflows";
    static final String ERROR_SPIKE = "errorSpike";
    private static final List<String> VIEWS = List.of(WORKFLOWS, ERROR_SPIKE);
    private static final List<String> STATUSES = List.of("running", "completed", "interrupted", "failed", "error");
    private static final List<String> TYPES = List.of("AGENT", "POSTED");
    private static final int DEFAULT_HOURS = 24;
    private static final int MAX_HOURS = 720;
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;
    // quvi-data 의 errorSpike 와 같은 창과 문턱이다.
    static final Duration SPIKE_WINDOW = Duration.ofMinutes(5);
    static final int SPIKE_THRESHOLD = 5;

    private final WorkflowRecords records;
    private final String person;
    private final ZoneId zone;
    private final Predicate<String> systemAdmin;
    private final IntSupplier budgetChars;
    private final Clock clock;

    public ListAgentWorkflowsTool(WorkflowRecords records, String person, ZoneId zone, Predicate<String> systemAdmin,
                                   IntSupplier budgetChars, Clock clock) {
        this.records = records;
        this.person = person;
        this.zone = zone;
        this.systemAdmin = systemAdmin;
        this.budgetChars = budgetChars;
        this.clock = clock;
    }

    public static ToolDefinition definition() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("view", Map.of("type", "string", "enum", VIEWS, "default", WORKFLOWS));
        p.put("userId", Map.of("type", "string", "description",
                "Part of the user ID, case-insensitive; exactUser: the whole id"));
        p.put("exactUser", Map.of("type", "boolean", "default", false, "description", "userId is the whole id"));
        p.put("sessionId", Map.of("type", "string", "description", "Turns of one conversation"));
        p.put("failed", Map.of("type", "boolean", "description", "true: only turns that failed — ended failed or in "
                + "error, or ended with a failure kind (a turn that answered that no model is registered is one). "
                + "false: only the others. Omit for both"));
        p.put("status", Map.of("type", "string", "enum", STATUSES, "description",
                "The turn's recorded state. interrupted: the process that ran it went away or a person stopped it — "
                        + "see interruptedReason; it is not a failure"));
        p.put("workflowType", Map.of("type", "string", "enum", TYPES, "description",
                "AGENT: a turn the agent ran. POSTED: a message a person left without calling the agent"));
        p.put("hours", Map.of("type", "integer", "default", DEFAULT_HOURS, "maximum", MAX_HOURS,
                "description", "Back from now; sessionId: 720; ignored with startFrom or minutes"));
        p.put("minutes", Map.of("type", "integer", "maximum", MAX_HOURS * 60, "description",
                "Under an hour; ignored with startFrom"));
        p.put("startFrom", Map.of("type", "string", "description",
                "ISO-8601, 2026-09-15 or 2026-09-15T13:00:00 in this conversation's time zone; a date alone = 00:00:00"));
        p.put("startTo", Map.of("type", "string", "description", "Same format; a date alone = 23:59:59"));
        p.put("sort", Map.of("type", "string", "description",
                "time,desc (default) or time,asc. Unknown: the default; the response names the one applied"));
        p.put("limit", Map.of("type", "integer", "default", DEFAULT_LIMIT, "maximum", MAX_LIMIT,
                "description", "Rows per page"));
        p.put("page", Map.of("type", "integer", "default", 0, "minimum", 0));
        p.put("offset", Map.of("type", "integer", "default", 0, "minimum", 0, "description",
                "The previous response's nextOffset, other arguments unchanged, to read the rest of a cut body"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of());
        schema.put("properties", p);
        return ToolDefinition.builder().name(NAME)
                .description("Finds this agent's Workflows (turns that actually ran) by time, user, conversation, state or "
                        + "whether they failed, newest first — the step before GetAgentWorkflowTrace when you have no "
                        + "workflowId (\"turns that failed in the last hour\", \"what this user ran today\"). Read-only, "
                        + "for a System Admin, over every conversation of this deployment. It reads the turn record, which "
                        + "outlives a restart; the log ring (GetAgentLog) does not. The data agent's Workflows are not here: "
                        + "ListWorkflows lists those. View errorSpike (no other argument): whether turns are failing right "
                        + "now — errors in the window (5m), the threshold and alerting. View workflows returns one page: "
                        + "totalElements (all matches), the startFrom and startTo and sort applied, and workflows with "
                        + "workflowId, sessionId, userId, workflowType, startedAt and endedAt (in this conversation's time "
                        + "zone), status, parentWorkflowId (a sub-run of another turn), triggerId (a Conversation Trigger "
                        + "opened it), interruptedReason and failure — failureKind: crash (the turn died unexpectedly), llm "
                        + "(the model call failed), loop (the tool loop gave up) or no-model (the turn ended answering "
                        + "that no model is registered; its status is completed), or a category an imported turn "
                        + "carries. No question, answer or tool result body is here — they stay in the conversation. The "
                        + "cause text of a failure is in the log ring while it holds it: GetAgentWorkflowTrace brings it "
                        + "with the turn. An unknown view, status or workflowType is rejected, not ignored. A body over 12000 "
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
            String view = OpsArguments.oneOf("view", OpsArguments.text(arguments, "view"), VIEWS);
            int offset = OpsArguments.number(arguments, "offset", 0, 0, Integer.MAX_VALUE);
            if (ERROR_SPIKE.equals(view)) {
                return OpsArguments.window(ERROR_SPIKE, offset, budgetChars.getAsInt(), spike(arguments));
            }
            return OpsArguments.window(WORKFLOWS, offset, budgetChars.getAsInt(), workflows(arguments));
        } catch (OpsArguments.Rejected e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }

    private Map<String, Object> spike(Map<String, Object> arguments) {
        for (String given : arguments.keySet()) {
            if (!"view".equals(given) && arguments.get(given) != null) {
                throw new OpsArguments.Rejected("view " + ERROR_SPIKE + " takes no other argument (got " + given + ")");
            }
        }
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        long errors = records.countFailed(now.minus(SPIKE_WINDOW), null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("errors", errors);
        out.put("alerting", errors >= SPIKE_THRESHOLD);
        out.put("window", "5m");
        out.put("threshold", SPIKE_THRESHOLD);
        return out;
    }

    private Map<String, Object> workflows(Map<String, Object> arguments) {
        String sessionId = OpsArguments.text(arguments, "sessionId");
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        LocalDateTime from = OpsArguments.moment(arguments, "startFrom", zone, false);
        LocalDateTime to = OpsArguments.moment(arguments, "startTo", zone, true);
        if (from == null) {
            Integer minutes = OpsArguments.number(arguments, "minutes", null, 1, MAX_HOURS * 60);
            int hours = sessionId != null ? MAX_HOURS : OpsArguments.number(arguments, "hours", DEFAULT_HOURS, 1, MAX_HOURS);
            from = now.minus(minutes != null ? Duration.ofMinutes(minutes) : Duration.ofHours(hours));
        }
        if (to != null && !from.isBefore(to)) {
            throw new OpsArguments.Rejected("startFrom is not before startTo");
        }
        String sort = OpsArguments.text(arguments, "sort");
        boolean ascending = sort != null && sort.toLowerCase(java.util.Locale.ROOT).replace(" ", "").equals("time,asc");
        int limit = OpsArguments.number(arguments, "limit", DEFAULT_LIMIT, 1, MAX_LIMIT);
        int page = OpsArguments.number(arguments, "page", 0, 0, 1_000_000);
        WorkflowRecords.Filter filter = new WorkflowRecords.Filter(OpsArguments.text(arguments, "userId"),
                Boolean.TRUE.equals(OpsArguments.flag(arguments, "exactUser")), sessionId,
                OpsArguments.oneOf("status", OpsArguments.text(arguments, "status"), STATUSES),
                OpsArguments.oneOf("workflowType", OpsArguments.text(arguments, "workflowType"), TYPES),
                OpsArguments.flag(arguments, "failed"), from, to);
        WorkflowRecords.Page found = records.page(filter, ascending, page, limit);
        List<Map<String, Object>> rows = new ArrayList<>();
        found.rows().forEach(r -> rows.add(row(r)));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("page", page);
        out.put("limit", limit);
        out.put("returnedCount", rows.size());
        out.put("totalElements", found.total());
        out.put("sort", ascending ? "time,asc" : "time,desc");
        out.put("startFrom", at(from));
        out.put("startTo", to == null ? null : at(to));
        out.put("workflows", rows);
        return out;
    }

    private Map<String, Object> row(WorkflowRecords.Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("workflowId", r.workflowId());
        m.put("sessionId", r.sessionId());
        m.put("userId", r.userId());
        m.put("workflowType", r.type());
        m.put("startedAt", at(r.startedAt()));
        m.put("endedAt", r.endedAt() == null ? null : at(r.endedAt()));
        m.put("status", r.status());
        if (r.parentWorkflowId() != null) {
            m.put("parentWorkflowId", r.parentWorkflowId());
        }
        if (r.triggerId() != null) {
            m.put("triggerId", r.triggerId());
        }
        if (r.interruptedReason() != null) {
            m.put("interruptedReason", r.interruptedReason());
        }
        if (r.failureCategory() != null) {
            m.put("failureKind", r.failureCategory());
        }
        return m;
    }

    private String at(LocalDateTime utc) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(utc.atZone(ZoneOffset.UTC).withZoneSameInstant(zone));
    }
}

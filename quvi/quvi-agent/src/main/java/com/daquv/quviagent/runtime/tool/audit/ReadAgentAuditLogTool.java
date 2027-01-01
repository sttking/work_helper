package com.daquv.quviagent.runtime.tool.audit;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.daquv.quviagent.contract.AuditApi;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.AuditKind;
import com.daquv.quviagent.relay.AuditLogAccess;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * quvi-data 의 {@code ReadAuditLog} 를 quring 의 Audit Log 에 — 화면이 그 사람에게 보이는 줄을 같은 조건으로 읽는다. 누가 어느 줄을
 * 읽는지는 부를 때마다 {@link AuditLogAccess} 가 정한다. 읽기는 감사에 남지 않는다.
 */
public final class ReadAgentAuditLogTool implements ToolHandler {

    public static final String NAME = "ReadAgentAuditLog";

    static final String CHANGES = "changes";
    static final String ALL = "all";
    private static final List<String> VIEWS = List.of(CHANGES, ALL);
    private static final List<String> KINDS = Arrays.stream(AuditKind.values()).map(Enum::name).toList();
    private static final int DEFAULT_LIMIT = 20;
    // 한 번에 싣는 응답 글자 수 — quvi-data 의 읽기 도구와 같다. 넘으면 잘라 offset 으로 이어 읽는다.
    static final int WINDOW = 12_000;

    private final AuditLogAccess access;
    private final String person;
    private final ZoneId zone;

    /**
     * @param person 그 턴을 연 계정
     * @param zone   그 턴의 시간대 — 날짜 인자가 이 시간대의 하루이고, 줄의 시각도 이 시간대로 낸다
     */
    public ReadAgentAuditLogTool(AuditLogAccess access, String person, ZoneId zone) {
        this.access = access;
        this.person = person;
        this.zone = zone;
    }

    static final String WHAT = "who signed in or was refused, which tokens were issued or refused, who changed "
            + "accounts, roles, Custom Roles, Groups, Request Attributes, apps, Announcements, Memory and "
            + "Skills, which write confirmations were asked and how they ended, and which tools conversations called";

    public static ToolDefinition definition() {
        Map<String, Object> properties = conditionProperties(CHANGES);
        properties.put("page", Map.of("type", "integer", "default", 0, "minimum", 0, "maximum",
                AuditLogAccess.MAX_PAGE));
        properties.put("limit", Map.of("type", "integer", "default", DEFAULT_LIMIT, "minimum", 1, "maximum",
                AuditLogAccess.MAX_SIZE, "description", "Lines per page, before consecutive lines are folded"));
        properties.put("offset", Map.of("type", "integer", "default", 0, "minimum", 0, "description",
                "The previous response's nextOffset, other arguments unchanged, to read the rest of a cut body"));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("required", List.of());
        schema.put("properties", properties);
        return ToolDefinition.builder()
                .name(NAME)
                .description("Reads this agent's Audit Log — " + WHAT + " — read-only, with the Audit Log "
                        + "screen's filters, paging and visibility for this conversation's person: a System Admin, "
                        + "Access Admin or Auditor reads every line; a Universe Admin only lines whose Actor shares a Universe with "
                        + "them through their Groups, and none without one. The data agent keeps its own Audit Log, not read "
                        + "here — Semantic Layer, Branch and Pull Request acts, the data agent's settings, SQL writes, "
                        + "sign-ins to the data agent and what came in on its API or MCP: read that one with ReadAuditLog, "
                        + "the data agent's tool, offered to the same reading roles, and answer a question about both from "
                        + "both; if ReadAuditLog is not among your tools, say that the data agent's record was not read. A "
                        + "tool call's arguments and result are not here, "
                        + "only their sizes. view changes, the screen's start, holds every line whose actionKind is not "
                        + "LOGIN, READ or OTHER, plus every blocked line; all holds every line. Returns one page, "
                        + "newest first: totalElements and totalPages in that view; viewCounts, the line count of both "
                        + "views; blockedCount and actionKindCounts, which ignore view and actionKind (kinds with no "
                        + "line are left out); and lines, each with auditLogId, loggedAt (in this conversation's time zone), actor, action, actionKind, target, allowed, reason, basis, and sessionId, workflowId, "
                        + "confirmationId, argBytes, resultBytes, callId and tokenId when the line has them. basis is the ground on which an act ran or was stopped: "
                        + "person (they decided this one act), allowance (they had said earlier not to be asked again), rule "
                        + "(nothing asked), limit (the organization's limit), app (the desktop app's own judgement) or product; on a "
                        + "question's line it is what made it ask: limit or rule. A line without it is older than the record of it, "
                        + "or of an act the app did not tell the ground of. limitVersion, beside a basis, is the number of the "
                        + "organization's limits in force at that moment (0: before any change was recorded) — ReadSettings, area limits, "
                        + "with it as id tells what each limit was. A person's own no is an answer: only what a limit, the "
                        + "app or the product stopped is blocked. A call "
                        + "sent to the data agent has callId on both its lines and tokenId on its TOOL_RESULT line: "
                        + "the data agent's lines for that call hold callId as their requestId, and tokenId (shared by the "
                        + "calls of one run) as their tokenId — pass either to ReadAuditLog's requestId or tokenId "
                        + "filter to read what the call did there. Consecutive lines with the "
                        + "same actor, action, target, allowed, reason and basis come as one line with count, firstAt, lastAt "
                        + "and repeats — each further line's auditLogId, loggedAt, ids and sizes. An unknown view or "
                        + "actionKind is rejected, not ignored. A body over " + WINDOW + " characters comes cut as "
                        + "bodyText (raw JSON text, cut mid-way) with totalChars and nextOffset.")
                .parameters(schema)
                .build();
    }

    /** 읽기가 받는 조건 — 보기·Actor·Action kind·Target·기간·Allowed. */
    static Map<String, Object> conditionProperties(String defaultView) {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("view", Map.of("type", "string", "enum", VIEWS, "default", defaultView));
        properties.put("actor", Map.of("type", "string", "description", "Part of the Actor, case-insensitive — a user "
                + "ID, or what acted when no person did (e.g. scim, audit-log-retention)"));
        properties.put("actionKind", Map.of("type", "string", "enum", KINDS, "description", "EDIT: an app, "
                + "Announcement, Signup Code, deployment setting or the signing key changed, or Memory and Skills "
                + "changed, committed, restored, imported or requested. ROLE: Custom Roles, an account changed by an "
                + "administrator, IdP role mappings, Groups, Request Attributes, SCIM. WRITE: a write confirmation "
                + "asked, approved, rejected, expired, cancelled or refused. LOGIN: sign-in steps and refusals, "
                + "sign-out, sign-up, a person changing their own account, tokens issued or refused. READ: Semantic "
                + "Context read from the data agent. OTHER: tool "
                + "calls and results, an answer shared, a file saved, a retention purge, a refused Permission or "
                + "role"));
        properties.put("target", Map.of("type", "string", "description", "Part of the Target, or of the sessionId, "
                + "workflowId or confirmationId a line belongs to, case-insensitive — a tool name, user:<id>, "
                + "app:<id>, custom-role:<id> or group:<id>"));
        properties.put("from", Map.of("type", "string", "format", "date", "description",
                "First day, inclusive, like 2026-09-15, in this conversation's time zone"));
        properties.put("to", Map.of("type", "string", "format", "date", "description", "Last day, inclusive"));
        properties.put("allowed", Map.of("type", "boolean", "description", "false: only blocked lines. Omit for both"));
        return properties;
    }

    @Override
    public boolean canHandle(String toolName) {
        return NAME.equals(toolName);
    }

    @Override
    public String execute(WorkflowControl control, String toolCallId, String toolName, Map<String, Object> arguments) {
        // 사람부터 본다 — 읽을 수 없는 사람에게 어느 값이 틀렸는지 알려 주지 않는다(화면과 같다).
        if (!access.reads(person)) {
            return refused(arguments, CHANGES);
        }
        try {
            Conditions c = conditions(arguments, zone, CHANGES);
            int page = number(arguments, "page", 0, 0, AuditLogAccess.MAX_PAGE);
            int limit = number(arguments, "limit", DEFAULT_LIMIT, 1, AuditLogAccess.MAX_SIZE);
            int offset = number(arguments, "offset", 0, 0, Integer.MAX_VALUE);
            AuditLogAccess.Selection s = c.selection();
            AuditLogAccess.Query query = new AuditLogAccess.Query(s.from(), s.to(), s.actor(), s.kind(), s.target(),
                    s.allowed(), s.changes(), page, limit);
            Optional<AuditLogAccess.Read> read = access.read(person, query);
            if (read.isEmpty()) {
                return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, c.view() + ": " + AuditLogAccess.REFUSED);
            }
            return window(c.view(), offset, shape(read.get(), c.view(), page, limit));
        } catch (Rejected e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }

    /** 사람이 고른 보기와 그것이 거르는 줄. */
    record Conditions(String view, AuditLogAccess.Selection selection) {
    }

    /**
     * 읽기와 내보내기가 같은 조건을 같은 규칙으로 읽는다 — 화면처럼 모르는 갈래를 걸지 않고 넘기지 않는다. 오타 하나로 "막힌 줄만" 이
     * "전부" 가 되면 부른 쪽은 그것을 모른 채 결론을 낸다.
     *
     * @param zone        날짜 인자가 그 시간대의 하루다
     * @param defaultView 보기를 고르지 않았을 때 — 읽기는 화면처럼 바뀐 것·막힌 것, 파일은 첫 쪽이 없어 전부다
     */
    static Conditions conditions(Map<String, Object> arguments, ZoneId zone, String defaultView) {
        String asked = text(arguments, "view");
        String view = asked == null ? defaultView : oneOf("view", asked, VIEWS);
        String kind = oneOf("actionKind", text(arguments, "actionKind"), KINDS);
        LocalDate from = date(arguments, "from");
        LocalDate to = date(arguments, "to");
        if (from != null && to != null && from.isAfter(to)) {
            throw new Rejected("from " + from + " is after to " + to);
        }
        return new Conditions(view, new AuditLogAccess.Selection(
                from == null ? null : from.atStartOfDay(zone).toInstant(),
                to == null ? null : to.plusDays(1).atStartOfDay(zone).toInstant(),
                fragment(arguments, "actor"), kind == null ? null : AuditKind.valueOf(kind),
                fragment(arguments, "target"), flag(arguments, "allowed"), view.equals(CHANGES)));
    }

    /** 읽는 역할이 없는 사람에게 — 고른 보기를 앞에 세운다. 값은 보지 않는다. */
    static String refused(Map<String, Object> arguments, String defaultView) {
        Object asked = arguments.get("view");
        String shown = asked instanceof String v && !v.isBlank() ? v.strip() : defaultView;
        return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, shown + ": " + AuditLogAccess.REFUSED);
    }

    private Map<String, Object> shape(AuditLogAccess.Read read, String view, int page, int limit) {
        AuditApi.AuditCounts counts = read.counts();
        long total = view.equals(CHANGES) ? counts.changes() : counts.all();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("page", page);
        out.put("limit", limit);
        out.put("totalElements", total);
        out.put("totalPages", (total + limit - 1) / limit);
        Map<String, Long> views = new LinkedHashMap<>();
        views.put(CHANGES, counts.changes());
        views.put(ALL, counts.all());
        out.put("viewCounts", views);
        out.put("blockedCount", counts.blocked());
        // 줄이 없는 갈래는 뺀다 — 0 이 매 호출의 문맥을 먹는다.
        Map<String, Long> kinds = new LinkedHashMap<>();
        counts.kinds().forEach((k, n) -> {
            if (n != null && n > 0) {
                kinds.put(k, n);
            }
        });
        out.put("actionKindCounts", kinds);
        out.put("lines", fold(read.page().items()));
        return out;
    }

    // 화면처럼 이어진 같은 줄(Actor·Action·Target·Allowed·Reason·Basis)을 한 줄로 접는다 — 몇 분 이어진 막힌 로그인이 page 를 채워 그
    // 사이의 변경을 밀어내지 않게. 낱낱의 줄은 repeats 에 남는다. 접기는 page 안에서만이다.
    private List<Map<String, Object>> fold(List<AuditApi.AuditLine> rows) {
        List<Map<String, Object>> lines = new ArrayList<>();
        int i = 0;
        while (i < rows.size()) {
            AuditApi.AuditLine head = rows.get(i);
            int end = i + 1;
            while (end < rows.size() && sameLine(head, rows.get(end))) {
                end++;
            }
            Map<String, Object> line = line(head);
            if (end - i > 1) {
                line.put("count", end - i);
                line.put("firstAt", at(rows.get(end - 1).at()));
                line.put("lastAt", at(head.at()));
                line.put("repeats", rows.subList(i + 1, end).stream().map(this::repeat).toList());
            }
            lines.add(line);
            i = end;
        }
        return lines;
    }

    private static boolean sameLine(AuditApi.AuditLine a, AuditApi.AuditLine b) {
        return a.allowed() == b.allowed() && same(a.by(), b.by()) && same(a.action(), b.action())
                && same(a.target(), b.target()) && same(a.reason(), b.reason()) && same(a.basis(), b.basis());
    }

    // 화면과 같이 빈 값과 없는 값을 같게 본다.
    private static boolean same(String a, String b) {
        return Objects.equals(a == null ? "" : a, b == null ? "" : b);
    }

    private Map<String, Object> line(AuditApi.AuditLine r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("auditLogId", r.id());
        m.put("loggedAt", at(r.at()));
        m.put("actor", r.by());
        m.put("action", r.action());
        m.put("actionKind", r.kind());
        putIfPresent(m, "target", r.target());
        m.put("allowed", r.allowed());
        putIfPresent(m, "reason", r.reason());
        putIfPresent(m, "basis", r.basis());
        putBelonging(m, r);
        return m;
    }

    private Map<String, Object> repeat(AuditApi.AuditLine r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("auditLogId", r.id());
        m.put("loggedAt", at(r.at()));
        putBelonging(m, r);
        return m;
    }

    // 대화·턴·확인·크기·호출 id·token id 는 도구 호출과 확인의 줄에만 있다 — 빈 칸은 싣지 않는다.
    private static void putBelonging(Map<String, Object> m, AuditApi.AuditLine r) {
        putIfPresent(m, "limitVersion", r.limitVersion());
        putIfPresent(m, "sessionId", r.sessionId());
        putIfPresent(m, "workflowId", r.workflowId());
        putIfPresent(m, "confirmationId", r.confirmationId());
        putIfPresent(m, "argBytes", r.argBytes());
        putIfPresent(m, "resultBytes", r.resultBytes());
        putIfPresent(m, "callId", r.callId());
        putIfPresent(m, "tokenId", r.tokenId());
    }

    private static void putIfPresent(Map<String, Object> m, String key, Object value) {
        if (value != null && !(value instanceof String s && s.isEmpty())) {
            m.put(key, value);
        }
    }

    private String at(long epochMs) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(epochMs).atZone(zone));
    }

    private static String window(String view, int from, Map<String, Object> data) {
        String body;
        try {
            body = JsonMappers.DEFAULT.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR, view + ": the response could not be read");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("view", view);
        if (from == 0 && body.length() <= WINDOW) {
            out.put("body", data);
            return ToolResponse.success(out);
        }
        if (from >= body.length()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "offset " + from + " is outside the body of " + body.length() + " characters");
        }
        int to = Math.min(body.length(), from + WINDOW);
        out.put("totalChars", body.length());
        out.put("offset", from);
        out.put("nextOffset", to < body.length() ? to : null);
        out.put("bodyText", body.substring(from, to));
        return ToolResponse.success(out);
    }

    private static String oneOf(String field, String value, List<String> allowed) {
        if (value == null) {
            return null;
        }
        for (String a : allowed) {
            if (a.equalsIgnoreCase(value)) {
                return a;
            }
        }
        throw new Rejected(field + " `" + value + "` is not one of " + allowed);
    }

    private static String text(Map<String, Object> arguments, String field) {
        Object v = arguments.get(field);
        if (v == null) {
            return null;
        }
        if (!(v instanceof String s)) {
            throw new Rejected(field + " is a string");
        }
        return s.isBlank() ? null : s.strip();
    }

    private static String fragment(Map<String, Object> arguments, String field) {
        String v = text(arguments, field);
        if (v != null && v.length() > AuditLogAccess.MAX_FRAGMENT) {
            throw new Rejected(field + " is at most " + AuditLogAccess.MAX_FRAGMENT + " characters");
        }
        return v;
    }

    private static LocalDate date(Map<String, Object> arguments, String field) {
        String value = text(arguments, field);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new Rejected(field + " `" + value + "` is not a date like 2026-09-15");
        }
    }

    private static int number(Map<String, Object> arguments, String field, int fallback, int min, int max) {
        Object v = arguments.get(field);
        if (v == null) {
            return fallback;
        }
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) {
            throw new Rejected(field + " is a whole number");
        }
        long value = n.longValue();
        if (value < min || value > max) {
            throw new Rejected(field + " is " + min + " to " + max);
        }
        return (int) value;
    }

    private static Boolean flag(Map<String, Object> arguments, String field) {
        Object v = arguments.get(field);
        if (v == null) {
            return null;
        }
        if (!(v instanceof Boolean b)) {
            throw new Rejected(field + " is true or false");
        }
        return b;
    }

    static final class Rejected extends RuntimeException {
        Rejected(String message) {
            super(message, null, false, false);
        }
    }
}

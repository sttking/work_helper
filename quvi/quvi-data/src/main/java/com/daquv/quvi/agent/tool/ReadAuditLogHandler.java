package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ReadAuditLogArgs;
import com.daquv.quvi.controller.AuditLogController;
import com.daquv.quvi.dto.audit.AuditLogRowDto;
import com.daquv.quvi.service.audit.AuditActionKind;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.util.Strings;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * ReadAuditLog — Audit Log 화면이 읽는 것을 화면과 같은 컨트롤러로 읽는다. 누가 읽을 수 있는지와 어느 줄이 보이는지(Universe Admin 은
 * 자기 Universe 사람의 줄만)는 컨트롤러가 이 스레드에 실린 신원으로 정한다.
 */
public class ReadAuditLogHandler extends AbstractToolHandler<ToolState, ReadAuditLogArgs> {

    private static final String CHANGES = "changes";
    private static final List<String> VIEWS = List.of(CHANGES, "all");
    private static final List<String> KINDS = Arrays.stream(AuditActionKind.values()).map(Enum::name).toList();
    private static final int DEFAULT_LIMIT = 20;

    private final AuditLogController auditLog;

    /** auditLog 가 null 이면 NOT_CONFIGURED 로 답한다. */
    public ReadAuditLogHandler(AuditLogController auditLog) {
        super(ReadAuditLogArgs.class);
        this.auditLog = auditLog;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.READ_AUDIT_LOG.matches(toolName);
    }

    @Override
    public boolean concurrentSafe(String toolName) {
        return true;
    }

    @Override
    protected String handle(ToolState state, String toolName, ReadAuditLogArgs args) {
        if (auditLog == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "the Audit Log cannot be read here");
        }
        ReadAuditLogArgs a = args == null
                ? new ReadAuditLogArgs(null, null, null, null, null, null, null, null, null, null, null, null, null, null) : args;
        try {
            // 컨트롤러는 모르는 갈래·채널·범위를 걸지 않고 넘긴다(옛 링크가 목록을 비우지 않게). 여기서는 거절한다 — 오타 하나로
            // "막힌 줄만" 이 "전부" 가 되면 모델은 그것을 모른 채 결론을 낸다.
            String view = Strings.stripToNull(a.view()) == null ? CHANGES
                    : ReadToolResponse.oneOf("view", a.view(), VIEWS);
            String kind = ReadToolResponse.oneOf("actionKind", Strings.stripToNull(a.actionKind()), KINDS);
            String channel = ReadToolResponse.oneOf("channel", Strings.stripToNull(a.channel()), AuditOrigin.CHANNELS);
            LocalDate from = date("from", a.from());
            LocalDate to = date("to", a.to());
            int page = a.page() == null ? 0 : a.page();
            if (page < 0) {
                throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT, "page starts at 0");
            }
            int limit = AuditLogService.safeSize(a.limit() == null ? DEFAULT_LIMIT : a.limit());
            return ReadToolResponse.read(view, a.offset(), () -> {
                var response = auditLog.read(Strings.stripToNull(a.actor()), kind, Strings.stripToNull(a.target()),
                        from, to, a.allowed(), Strings.stripToNull(a.actionPrefix()), channel, Strings.stripToNull(a.tokenId()),
                        Strings.stripToNull(a.requestId()), view, null, page, limit, null);
                return response.getBody() == null ? null : shape(response.getBody().getData());
            });
        } catch (ReadToolResponse.Rejected e) {
            return e.response;
        }
    }

    private static LocalDate date(String field, String raw) {
        String value = Strings.stripToNull(raw);
        if (value == null) {
            return null;
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeParseException e) {
            throw new ReadToolResponse.Rejected(ToolResponse.INVALID_ARGUMENT,
                    field + " `" + value + "` is not a date like 2026-09-15");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> shape(Map<String, Object> body) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("page", body.get("page"));
        out.put("limit", body.get("size"));
        out.put("totalElements", body.get("totalElements"));
        out.put("totalPages", body.get("totalPages"));
        out.put("viewCounts", body.get("viewCounts"));
        out.put("blockedCount", body.get("blockedCount"));
        // 줄이 없는 갈래는 뺀다 — 열여섯 갈래의 0 이 매 호출의 문맥을 먹는다.
        Map<String, Long> kinds = new LinkedHashMap<>();
        ((Map<String, Long>) body.get("actionKindCounts")).forEach((k, n) -> {
            if (n != null && n > 0) {
                kinds.put(k, n);
            }
        });
        out.put("actionKindCounts", kinds);
        out.put("lines", fold((List<AuditLogRowDto>) body.get("rows")));
        return out;
    }

    // 화면처럼 이어진 같은 줄(Actor·Action·Target·Allowed·Reason)을 한 줄로 접는다 — 몇 분 이어진 막힌 로그인이 page 를 채워 그
    // 사이의 변경을 밀어내지 않게. 낱낱의 줄은 repeats 에 남는다. 접기는 page 안에서만이다.
    private static List<Map<String, Object>> fold(List<AuditLogRowDto> rows) {
        List<Map<String, Object>> lines = new ArrayList<>();
        int i = 0;
        while (i < rows.size()) {
            AuditLogRowDto head = rows.get(i);
            int end = i + 1;
            while (end < rows.size() && sameLine(head, rows.get(end))) {
                end++;
            }
            Map<String, Object> line = line(head);
            if (end - i > 1) {
                line.put("count", end - i);
                line.put("firstAt", rows.get(end - 1).loggedAt());
                line.put("lastAt", head.loggedAt());
                line.put("repeats", rows.subList(i + 1, end).stream().map(ReadAuditLogHandler::repeat).toList());
            }
            lines.add(line);
            i = end;
        }
        return lines;
    }

    private static boolean sameLine(AuditLogRowDto a, AuditLogRowDto b) {
        return a.allowed() == b.allowed() && same(a.actor(), b.actor()) && same(a.action(), b.action())
                && same(a.target(), b.target()) && same(a.reason(), b.reason());
    }

    // 화면과 같이 빈 값과 없는 값을 같게 본다.
    private static boolean same(String a, String b) {
        return Objects.equals(a == null ? "" : a, b == null ? "" : b);
    }

    private static Map<String, Object> line(AuditLogRowDto r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("auditLogId", r.auditLogId());
        m.put("loggedAt", r.loggedAt());
        m.put("actor", r.actor());
        m.put("action", r.action());
        m.put("actionKind", r.actionKind());
        putIfPresent(m, "target", r.target());
        m.put("allowed", r.allowed());
        putIfPresent(m, "reason", r.reason());
        putOrigin(m, r);
        return m;
    }

    private static Map<String, Object> repeat(AuditLogRowDto r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("auditLogId", r.auditLogId());
        m.put("loggedAt", r.loggedAt());
        putOrigin(m, r);
        return m;
    }

    // 요청 없이 남은 줄(스케줄러·Assignment Condition·agent 의 tool 호출)은 출처 칸이 비어 있다 — 빈 칸은 싣지 않는다.
    private static void putOrigin(Map<String, Object> m, AuditLogRowDto r) {
        putIfPresent(m, "requestSummary", r.requestSummary());
        putIfPresent(m, "clientIp", r.clientIp());
        putIfPresent(m, "channel", r.channel());
        putIfPresent(m, "requestId", r.requestId());
        putIfPresent(m, "userAgent", r.userAgent());
        putIfPresent(m, "tokenId", r.tokenId());
        putIfPresent(m, "actingClient", r.actingClient());
    }

    private static void putIfPresent(Map<String, Object> m, String key, Object value) {
        if (value != null && !(value instanceof String s && s.isEmpty())) {
            m.put(key, value);
        }
    }
}

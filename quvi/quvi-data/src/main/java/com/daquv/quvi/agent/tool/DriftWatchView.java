package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.DriftWatchViewArgs;
import com.daquv.quvi.agent.tool.settings.DriftWatchReading;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.SlDriftWatchController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.service.sl.drift.DriftKind;
import com.daquv.quvi.service.sl.drift.DriftRead;

/**
 * ListTables area driftWatch view drift — Semantic Layer 화면 Drift 탭이 보이는 것(DB Source 마다의 마지막 읽기와 Drift)을 그 탭과
 * 같은 컨트롤러로 읽는다. 꺼진 Universe 는 탭처럼 Drift 를 싣지 않는다.
 */
public class DriftWatchView implements SettingAreaPart {

    static final String VIEW = "drift";
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;
    private static final List<String> STATUSES = List.of("OPEN", "RESOLVED");

    private final SlDriftWatchController drift;

    public DriftWatchView(SlDriftWatchController drift) {
        this.drift = drift;
    }

    @Override
    public String area() {
        return "driftWatch";
    }

    @Override
    public List<SettingAction> views() {
        return List.of(new SettingAction(VIEW, "What Drift Watch found, as the Drift tab shows it. A Drift is a Semantic "
                + "Table or Semantic Column of main whose physical table or column a DB Source no longer shows "
                + "(TABLE_GONE, COLUMN_GONE — seen in two reads in a row), or a DB comment that differs from the one "
                + "recorded at import (COMMENT_CHANGED, with recordedComment, currentComment and the current "
                + "description). Drift Watch only flags, and a Drift closes only when a read no longer sees "
                + "it on main: a fix is made on this conversation's Branch and merged, and the merge rereads the flagged "
                + "tables it changed, so the Drift closes soon after the merge. A gone column: re-import its "
                + "table with ImportTables source db, which marks it DEPRECATED. A gone table: delete the Semantic Table "
                + "or point it at the table's new name. A COMMENT_CHANGED is decided by "
                + "the operator: adopt — re-import the table with ImportTables source db and set the description to the "
                + "new comment — or keep — re-import only, which records the new comment and leaves the description "
                + "as it is. Returns enabled (when off, nothing more), periodHours, lastRunAt, "
                + "mayOperate (whether this person may switch Drift Watch and its DB Sources), openCount, sources — each bound "
                + "DB Source's universeSourceId, label, enabled and lastRead: result READ with tablesRead, FAILED with "
                + "reason, EMPTY, OFF, NEVER or READING (its first read after a switch was turned on has not ended; "
                + "openCount is null until it ends, unless Drift are already open). A DB Source not READ is not judged and its Drift stay as they were, so "
                + "finding none there does not mean there are none. Then total, shown and items of the chosen status, "
                + "in the order found: key, kind, universeSourceId, schemaName, tableName, "
                + "column, semanticTableName, semanticColumnName, firstSeenAt, lastSeenAt, resolvedAt, streak (reads "
                + "in a row that saw it) and status.",
                List.of(SettingField.of("status", "string").oneOf(STATUSES).note("Default OPEN"),
                        SettingField.of("kind", "string").oneOf(kindNames()).note("Omit for every kind"),
                        SettingField.of("limit", "integer").note("Default " + DEFAULT_LIMIT + ", 1 to " + MAX_LIMIT))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        DriftWatchViewArgs args = ReadToolResponse.bind(filters, DriftWatchViewArgs.class);
        String status = args.status() == null ? "OPEN" : args.status().strip().toUpperCase(Locale.ROOT);
        if (!STATUSES.contains(status)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "status `" + args.status() + "` is not one of "
                    + STATUSES);
        }
        String kind = args.kind() == null || args.kind().isBlank() ? null
                : args.kind().strip().toUpperCase(Locale.ROOT);
        if (kind != null && !kindNames().contains(kind)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "kind `" + args.kind() + "` is not one of "
                    + kindNames());
        }
        int limit = args.limit() == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, args.limit()));
        return ReadToolResponse.read(VIEW, offset, () -> read(universeId, status, kind, limit));
    }

    private Map<String, Object> read(Long universeId, String status, String kind, int limit) {
        Map<String, Object> view = dataOf(drift.view(universeId));
        Map<String, Object> out = new LinkedHashMap<>();
        boolean enabled = Boolean.TRUE.equals(view.get("enabled"));
        out.put("enabled", enabled);
        out.put("periodHours", view.get("periodHours"));
        out.put("lastRunAt", view.get("lastRunAt"));
        out.put("mayOperate", view.get("canOperate"));
        if (!enabled) {
            out.put("message", "Drift Watch is off for this Universe, so it reads nothing and no Drift is shown. "
                    + "Turning it on is EditTable area driftWatch.");
            return out;
        }
        out.put("openCount", DriftWatchReading.openCount(view, listOf(view.get("sources"))));
        out.put("sources", sources(view));
        List<Map<String, Object>> matched = new ArrayList<>();
        for (Map<String, Object> item : listOf(view.get("items"))) {
            if (!status.equals(item.get("status"))) continue;
            if (kind != null && !kind.equals(String.valueOf(item.get("kind")))) continue;
            matched.add(item);
        }
        out.put("total", matched.size());
        out.put("shown", Math.min(limit, matched.size()));
        out.put("items", matched.subList(0, Math.min(limit, matched.size())));
        return out;
    }

    // 읽기가 실패한 DB Source 의 Drift 는 판정되지 않고 그대로 남는다 — "찾은 것 없음" 과 "읽지 못함" 을 가르려고 읽기를 함께 싣는다.
    private static List<Map<String, Object>> sources(Map<String, Object> view) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> s : listOf(view.get("sources"))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("universeSourceId", s.get("universeSourceId"));
            row.put("label", s.get("label"));
            row.put("enabled", s.get("enabled"));
            Object last = s.get("lastRead");
            if (!Boolean.TRUE.equals(s.get("enabled"))) {
                row.put("lastRead", Map.of("result", "OFF"));
            } else if (DriftWatchReading.reading(s)) {
                row.put("lastRead", Map.of("result", DriftWatchReading.READING));
            } else if (last instanceof DriftRead r) {
                Map<String, Object> read = new LinkedHashMap<>();
                read.put("at", r.getAt());
                read.put("result", r.getResult());
                read.put("tablesRead", r.getTablesRead());
                if (r.getReason() != null) {
                    read.put("reason", r.getReason());
                }
                row.put("lastRead", read);
            } else {
                row.put("lastRead", Map.of("result", "NEVER"));
            }
            out.add(row);
        }
        return out;
    }

    private static List<String> kindNames() {
        return Arrays.stream(DriftKind.values()).map(Enum::name).toList();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listOf(Object value) {
        return value instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}

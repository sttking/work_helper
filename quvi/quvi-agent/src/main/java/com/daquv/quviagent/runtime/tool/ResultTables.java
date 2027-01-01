package com.daquv.quviagent.runtime.tool;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * 도구 결과 글의 모양에서 결과 표의 좌표({@code workflowId}·{@code index})와 머리(열 이름·행 수)를 읽는다 — 어느 서버·어느 도구의
 * 결과든 같은 규칙이다. 화면에는 이것만 나가고, 행은 펼칠 때 보는 사람의 신원으로 page 도구({@link #isPageTool})가 다시 낸다.
 *
 * <p>두 모양이다: 답 하나({@code workflowId} 와 항목 목록 {@code sqls[]}, 항목마다 {@code index})와 page 하나({@code workflowId}·
 * {@code index}·{@code columns}·{@code rows}). 항목의 SQL·조회 기준·적용된 Access Rule 이름표·열의 표시 이름·파일 링크도 함께 읽는다.
 *
 * <p>좌표가 없는 결과와 읽을 수 없는 글(릴레이가 상한에서 자른 글 포함)은 표가 없다.
 */
public final class ResultTables {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    private ResultTables() {
    }

    /** 결과 표의 한 쪽을 부른 사람의 권한으로 읽는 도구인가 — 서버가 밝힌 입력·출력 schema 의 모양으로 정한다. */
    public static boolean isPageTool(McpToolSpec spec) {
        return spec.takes("workflowId", "index") && spec.returns("workflowId", "index", "columns", "rows", "hasMore");
    }

    /** 서버의 도구 가운데 page 도구의 이름. 없으면 null. */
    public static String pageTool(Collection<McpToolSpec> specs) {
        return specs.stream().filter(ResultTables::isPageTool).map(McpToolSpec::name).findFirst().orElse(null);
    }

    public static List<Entry.ResultTable> of(String result) {
        if (result == null) {
            return List.of();
        }
        JsonNode body;
        try {
            body = JsonMappers.DEFAULT.readTree(result);
        } catch (Exception e) {
            return List.of();
        }
        if (body == null || !body.isObject()) {
            return List.of();
        }
        String workflowId = body.path("workflowId").asText(null);
        if (workflowId == null || workflowId.isBlank()) {
            return List.of();
        }
        if (body.path("sqls").isArray()) {
            List<Entry.ResultTable> out = new ArrayList<>();
            for (JsonNode item : body.path("sqls")) {
                Entry.ResultTable table = table(workflowId, item);
                if (table != null) {
                    out.add(table);
                }
            }
            return out;
        }
        if (body.path("rows").isArray()) {
            Entry.ResultTable one = table(workflowId, body);
            return one == null ? List.of() : List.of(one);
        }
        return List.of();
    }

    // 실패한 항목은 그 자리에 실패로 남는다 — 답이 시도한 SQL 은 실패까지 다 보인다. 열이 없는 성공 항목은 표가 아니다.
    private static Entry.ResultTable table(String workflowId, JsonNode item) {
        if (!item.path("index").canConvertToInt()) {
            return null;
        }
        int index = item.path("index").asInt();
        if (item.hasNonNull("error")) {
            JsonNode error = item.get("error");
            String line = error.isTextual() ? error.asText()
                    : (error.path("code").asText("") + ": " + error.path("message").asText("")).trim();
            return new Entry.ResultTable(workflowId, index, null, null, false, null, null, false, null,
                    text(item, "sql"), null, line, null, null, null);
        }
        if (!item.path("columns").isArray() || item.path("columns").isEmpty()) {
            return null;
        }
        List<String> columns = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        List<String> types = new ArrayList<>();
        for (JsonNode c : item.path("columns")) {
            columns.add(c.isTextual() ? c.asText() : c.path("name").asText(""));
            labels.add(c.isTextual() ? null : text(c, "label"));
            types.add(c.isTextual() ? null : text(c, "type"));
        }
        Integer rowCount = item.path("rowCount").canConvertToInt() ? item.path("rowCount").asInt() : null;
        JsonNode breakdown = item.path("queryBreakdown");
        JsonNode downloads = item.path("downloads");
        List<Map<String, Object>> rules = new ArrayList<>();
        for (JsonNode rule : item.path("accessRules")) {
            if (rule.isObject()) {
                rules.add(JsonMappers.DEFAULT.convertValue(rule, MAP));
            }
        }
        return new Entry.ResultTable(workflowId, index, columns, rowCount, item.path("hasMore").asBoolean(false),
                labels, types, item.path("largeResult").asBoolean(false), text(item, "name"), text(item, "sql"),
                text(item, "notRerunnable"), null,
                breakdown.isObject() && !breakdown.isEmpty() ? JsonMappers.DEFAULT.convertValue(breakdown, MAP) : null,
                rules, downloads.isObject() && !downloads.isEmpty() ? JsonMappers.DEFAULT.convertValue(downloads, MAP)
                        : null);
    }

    private static String text(JsonNode node, String field) {
        return node.hasNonNull(field) ? node.get(field).asText() : null;
    }
}

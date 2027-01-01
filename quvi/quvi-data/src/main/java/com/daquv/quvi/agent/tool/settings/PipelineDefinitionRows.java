package com.daquv.quvi.agent.tool.settings;

import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData.Change;
import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.i18n.CardWords;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pipeline 정의를 확인 카드의 줄로 — 원천의 칸, Stream 의 칸, Column 하나가 한 줄이다. 정의의 값은 하나도 빠지지 않는다: 누르는 것이 그
 * 정의 전체의 승인이다. 차례도 값이다 — 새 테이블의 컬럼과 레코드 변환은 적힌 차례를 따른다.
 */
final class PipelineDefinitionRows {

    private static final List<String> STREAM_LISTS = List.of("columns", "children", "recordSteps");

    private final List<Change> rows = new ArrayList<>();
    // 새 Pipeline 이면 안 바뀐 줄이 없다.
    private final boolean fresh;

    private PipelineDefinitionRows(boolean fresh) {
        this.fresh = fresh;
    }

    /** @param before 저장된 정의. 새 Pipeline 이면 null */
    static List<Change> of(PipelineDefinition before, PipelineDefinition next) {
        JsonNode was = tree(before);
        JsonNode will = tree(next);
        PipelineDefinitionRows out = new PipelineDefinitionRows(before == null);
        for (String source : List.of("http", "db")) {
            out.fields("definition." + source, Said.of("def." + source), was.path(source), will.path(source), Set.of());
        }
        Map<String, JsonNode> oldStreams = byName(was.path("streams"), "table");
        Map<String, JsonNode> newStreams = byName(will.path("streams"), "table");
        out.order("definition.streams", Said.of("def.orderOf.streams"), oldStreams, newStreams);
        union(oldStreams, newStreams).forEach(table -> out.stream(table,
                oldStreams.getOrDefault(table, MissingNode.getInstance()),
                newStreams.getOrDefault(table, MissingNode.getInstance())));
        return out.rows;
    }

    private void stream(String table, JsonNode was, JsonNode will) {
        String at = "definition.streams." + table;
        Said name = Said.of("def.each.stream", "table", table);
        if (was.isMissingNode() || will.isMissingNode()) {
            if (!fresh) {
                rows.add(Change.named(at, name, was.isMissingNode() ? null : CardValue.word("value.exists"),
                        CardValue.word(will.isMissingNode() ? "value.deleted" : "value.created")));
            }
        }
        fields(at, name, was, will, Set.copyOf(STREAM_LISTS));
        for (String list : STREAM_LISTS) {
            Map<String, JsonNode> old = byName(was.path(list), "children".equals(list) ? "table" : "name");
            Map<String, JsonNode> now = byName(will.path(list), "children".equals(list) ? "table" : "name");
            order(at + "." + list, under(name, Said.of("def.orderOf." + list)), old, now);
            union(old, now).forEach(each -> row(at + "." + list + "." + each,
                    under(name, Said.of("def.each." + list, "name", each)), old.get(each), now.get(each)));
        }
    }

    // 이름으로 짝지은 줄은 차례를 말하지 못한다. 남은 것 뒤에 새것이 붙기만 했으면 새것의 줄로 충분하다.
    private void order(String at, Said name, Map<String, JsonNode> old, Map<String, JsonNode> now) {
        Set<String> appended = new LinkedHashSet<>(old.keySet());
        appended.retainAll(now.keySet());
        appended.addAll(now.keySet());
        if (!old.isEmpty() && !List.copyOf(appended).equals(List.copyOf(now.keySet()))) {
            rows.add(Change.named(at + " order", name, old.keySet(), now.keySet()));
        }
    }

    private void fields(String at, Said name, JsonNode was, JsonNode will, Set<String> apart) {
        Set<String> keys = new LinkedHashSet<>();
        will.fieldNames().forEachRemaining(keys::add);
        was.fieldNames().forEachRemaining(keys::add);
        keys.stream().filter(k -> !apart.contains(k)).forEach(k -> row(at + "." + k, under(name, nameOf(k)),
                was.get(k), will.get(k), k));
    }

    private void row(String target, Said name, JsonNode was, JsonNode will) {
        row(target, name, was, will, null);
    }

    private void row(String target, Said name, JsonNode was, JsonNode will, String key) {
        CardValue from = value(key, was);
        CardValue to = value(key, will);
        if (from.raw() == null && to.raw() == null) {
            return;
        }
        Change row = Change.named(target, name, from, to);
        rows.add(from.raw() != null && from.raw().equals(to.raw()) ? row.unchanged() : row);
    }

    private static Said under(Said parent, Said child) {
        return Said.of("def.under", "parent", parent, "child", child);
    }

    private static CardValue value(String key, JsonNode node) {
        if (node == null || node.isNull() || node.isContainerNode() && node.isEmpty()) {
            return CardValue.NONE;
        }
        if (node.isContainerNode()) {
            return CardValue.coded(node, spoken(key, node));
        }
        return node.isBoolean() ? CardValue.on(node.booleanValue())
                : CardValue.code("def." + key, node.asText());
    }

    private static Said spoken(String key, JsonNode node) {
        if (node.isObject()) {
            List<Said> parts = new ArrayList<>();
            node.fields().forEachRemaining(e -> {
                if (!e.getValue().isContainerNode() || !e.getValue().isEmpty()) {
                    parts.add(Said.of("def.pair", "name", nameOf(e.getKey()), "value",
                            spoken(e.getKey(), e.getValue())));
                }
            });
            return Said.list(parts);
        }
        if (node.isArray()) {
            List<Said> parts = new ArrayList<>();
            node.forEach(n -> parts.add(n.isContainerNode() ? Said.of("def.grouped", "value", spoken(key, n))
                    : spoken(key, n)));
            return Said.list(parts);
        }
        CardValue one = value(key, node);
        return one.said() == null ? Said.of("value.none") : one.said();
    }

    // query·headers 의 열쇠는 원천이 정한 이름이라 문구가 없다 — 그대로 선다.
    private static Said nameOf(String key) {
        return CardWords.has("def." + key) ? Said.of("def." + key) : Said.data(key);
    }

    private static Map<String, JsonNode> byName(JsonNode list, String key) {
        Map<String, JsonNode> out = new LinkedHashMap<>();
        int n = 0;
        for (JsonNode one : list) {
            n++;
            String name = one.path(key).asText("");
            out.put(name.isEmpty() || out.containsKey(name) ? "#" + n : name, one);
        }
        return out;
    }

    private static Set<String> union(Map<String, JsonNode> old, Map<String, JsonNode> now) {
        Set<String> out = new LinkedHashSet<>(now.keySet());
        out.addAll(old.keySet());
        return out;
    }

    private static JsonNode tree(PipelineDefinition definition) {
        return definition == null ? MissingNode.getInstance() : JsonMappers.DEFAULT.valueToTree(definition);
    }
}

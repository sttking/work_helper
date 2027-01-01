package com.daquv.quvi.service.sql.access;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.entity.AccessRuleType;

import lombok.extern.slf4j.Slf4j;

/**
 * 열 권한({@code type: column}) 규칙의 자리를 <b>식별자로</b> 채우고, 그 결과 보이는 컬럼 집합을 낸다.
 *
 * <p><b>왜 값 치환과 갈라져 있나.</b> {@link PlaceholderFiller} 가 채우는 것은 <b>값</b>이라 따옴표를
 * 두른다 — 행 권한의 {@code dept = {{dept}}} 가 {@code dept = '1000'} 이 되는 그 일이다. 그런데
 * 열 권한의 자리는 값이 아니라 <b>컬럼 이름</b>이다. 같은 규칙으로 채우면
 * {@code SELECT {{cols}}} 가 {@code SELECT 'asset_code', 'status'} 가 되어, 뷰가 컬럼 대신
 * 문자열 상수 두 개를 내보낸다. SQL 은 멀쩡히 돌고 제한은 사라진다 — 그래서 자리를 갈랐다.
 *
 * <p><b>아는 이름만 꽂는다.</b> 채울 값이 그 semantic table 의 컬럼이 아니면 그 자리를 <b>안 채운다</b> —
 * 임의 문자열을 식별자로 꽂으면 그것이 곧 주입이다. 안 채운 자리는 종전대로 남아 filler 로 가거나
 * fail-closed 된다.
 */
@Slf4j
public final class AccessColumnVisibility {

    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{\\{\\s*(" + RequestAttributes.NAME + ")\\s*\\}\\}");

    /** 이름 하나(수식자는 group 1)만 적힌 투영 원소인가 — 별칭·함수·식이 섞이면 보이는 이름을 여기서 단정할 수 없다. */
    // \p{L} 이어야 한글 컬럼 규칙도 판정된다 — 영문만 받으면 그 semantic table 은 좁혀지지 않아 가린 열까지 LLM 에게 보인다.
    private static final Pattern BARE_IDENTIFIER = Pattern.compile(
            "(?:([\\p{L}_][\\p{L}\\p{N}_]*)\\s*\\.\\s*)?([\\p{L}_][\\p{L}\\p{N}_]*)");

    private AccessColumnVisibility() {}

    /**
     * 열 Access Rule 원문의 {@code {{변수}}} 를 이번 요청의 속성으로 채운다 — 값이 아니라 식별자로.
     *
     * @param columns 그 semantic table 의 컬럼 사전({@code lower(이름)} → 물리 컬럼명). 여기 없는 값은 안 꽂는다
     * @return 채운 원문. 채울 수 없는 자리는 토큰 그대로 남는다
     */
    public static String fillIdentifiers(String expression, Map<String, String> columns,
                                         RequestAttributes attributes, String semanticTable) {
        if (expression == null || expression.isEmpty() || attributes == null || attributes.isEmpty()) {
            return expression;
        }
        Matcher matcher = PLACEHOLDER.matcher(expression);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            String rendered = identifiers(matcher.group(1), attributes.values(matcher.group(1)), columns,
                    semanticTable);
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement(rendered != null ? rendered : matcher.group()));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** 채울 수 없으면 {@code null} — 속성이 안 왔거나, 그 semantic table 의 컬럼이 아닌 이름이 섞였다. */
    private static String identifiers(String placeholder, List<String> values, Map<String, String> columns,
                                      String semanticTable) {
        if (values == null) {
            return null;
        }
        if (values.isEmpty()) {
            // 빈 목록은 "보이는 컬럼이 하나도 없다" 인데, 투영이 빈 뷰는 SQL 이 아니다.
            // 채우지 않고 남기면 mandatory 인 열 권한이 쿼리를 거부한다 — 그쪽이 맞다.
            return null;
        }
        List<String> out = new ArrayList<>(values.size());
        for (String value : values) {
            String column = value == null ? null : columns.get(value.strip().toLowerCase(Locale.ROOT));
            if (column == null) {
                // 거부(fail-closed)로 끝나는 정책 결과라 INFO 다. 값은 Request Attribute 라 싣지 않고 자리 이름만 싣는다.
                log.info("열 권한 자리 {{{}}} 에 Semantic Table '{}' 의 컬럼이 아닌 값이 와서 채우지 않는다",
                        placeholder, semanticTable);
                return null;
            }
            out.add(column);
        }
        return String.join(", ", out);
    }

    /**
     * semantic table 이름 → 이번 요청자에게 <b>보이는</b> 컬럼 토큰들(논리 이름·물리 컬럼명 둘 다, 소문자).
     *
     * <p>목록을 <b>빠짐없이 아는</b> semantic table 만 담는다 — 못 채운 자리가 남았거나 별칭·식이 섞이면 그
     * semantic table 은 아예 빠진다. 반쯤 아는 목록으로 스키마를 좁히면 실재하는 컬럼이 이유 없이 사라진다.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Set<String>> visibleByTable(Map<String, Object> manifest,
                                                          RequestAttributes attributes) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return Map.of();
        }
        Map<String, Set<String>> bySemanticTable = new LinkedHashMap<>();
        for (Object entry : models) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> model = (Map<String, Object>) raw;
            Object name = model.get("name");
            if (name == null) {
                continue;
            }
            Set<String> visible = visibleOf(model, attributes);
            if (visible != null) {
                bySemanticTable.put(name.toString(), visible);
            }
        }
        return bySemanticTable;
    }

    /**
     * {@code null} = 이 semantic table 의 보이는 목록을 단정할 수 없다(열 권한이 없거나, 아직 못 채웠다).
     *
     * <p>{@code AccessShaper} 가 뷰의 투영을 만드는 것과 같은 답을 내야 한다 — 보이는 열 목록 규칙이 있으면
     * 그 합에서, 없으면 Semantic Table 의 열 전부에서 시작해, 조건이 참이 아닌 막을 열 규칙의 열을 뺀다.
     */
    @SuppressWarnings("unchecked")
    private static Set<String> visibleOf(Map<String, Object> model, RequestAttributes attributes) {
        List<?> rules = AccessRuleType.rulesOf(model);
        if (rules == null || rules.isEmpty()) {
            return null;
        }
        Map<String, String> columns = columnsOf(model);
        // AccessShaper 의 selfNames 와 같은 두 이름 — semantic table 이름과 물리 테이블 이름.
        Set<String> selfNames = new LinkedHashSet<>();
        AccessRuleFragments.addLower(selfNames, String.valueOf(model.get("name")));
        if (model.get("node_relation") instanceof Map<?, ?> relation && relation.get("alias") != null) {
            AccessRuleFragments.addLower(selfNames, relation.get("alias").toString());
        }
        Set<String> visible = new LinkedHashSet<>();
        Set<String> hidden = new LinkedHashSet<>();
        boolean sawColumnRule = false;
        for (Object ruleEntry : rules) {
            if (!(ruleEntry instanceof Map<?, ?> rule)) {
                continue;
            }
            Object type = rule.get("type");
            if (type == null || !AccessRuleType.COLUMN.token()
                    .equals(type.toString().strip().toLowerCase(Locale.ROOT))) {
                continue;
            }
            Object expression = rule.get("expression");
            if (expression == null || expression.toString().isBlank()) {
                continue;
            }
            Object condition = rule.get("condition");
            if (condition != null && !condition.toString().isBlank()) {
                if (attributes != null && AccessDenial.isTrue(condition.toString().strip(), attributes)) {
                    continue;
                }
                for (String element : expression.toString().split(",")) {
                    String token = element.strip();
                    if (token.isEmpty()) {
                        continue;
                    }
                    String physical = columns.get(token.toLowerCase(Locale.ROOT));
                    if (physical == null) {
                        // 셰이핑이 그 규칙을 거부한다 — 여기서 반쯤 좁히면 거부 사유와 다른 그림이 나간다.
                        return null;
                    }
                    hidden.add(physical.toLowerCase(Locale.ROOT));
                }
                continue;
            }
            sawColumnRule = true;
            String filled = fillIdentifiers(expression.toString().strip(), columns, attributes,
                    String.valueOf(model.get("name")));
            for (String element : filled.split(",")) {
                Matcher identifier = BARE_IDENTIFIER.matcher(element.strip());
                if (!identifier.matches() || (identifier.group(1) != null
                        && !selfNames.contains(identifier.group(1).toLowerCase(Locale.ROOT)))) {
                    // 남은 placeholder · 별칭 · 함수 — 무엇이 보이는지 단정할 수 없다. 다른 이름으로 수식된
                    // 열은 셰이핑이 규칙째 거부하므로 여기서도 좁히지 않는다.
                    return null;
                }
                visible.add(identifier.group(2).toLowerCase(Locale.ROOT));
            }
        }
        if (sawColumnRule ? visible.isEmpty() : hidden.isEmpty()) {
            return null;
        }
        if (!sawColumnRule) {
            for (String physical : columns.values()) {
                visible.add(physical.toLowerCase(Locale.ROOT));
            }
        }
        // 논리 이름으로 적힌 것과 물리 컬럼명이 섞여 들어오므로 짝을 함께 담고, 막을 열은 짝째 뺀다.
        Set<String> expanded = new LinkedHashSet<>(visible);
        for (Map.Entry<String, String> column : columns.entrySet()) {
            String physical = column.getValue().toLowerCase(Locale.ROOT);
            if (hidden.contains(physical)) {
                expanded.remove(column.getKey());
                expanded.remove(physical);
            } else if (visible.contains(column.getKey()) || visible.contains(physical)) {
                expanded.add(column.getKey());
                expanded.add(physical);
            }
        }
        return expanded;
    }

    /** {@code lower(논리 이름 또는 물리 컬럼명)} → 물리 컬럼명. */
    @SuppressWarnings("unchecked")
    public static Map<String, String> columnsOf(Map<String, Object> model) {
        Map<String, String> canonical = new LinkedHashMap<>();
        if (!(model.get("columns") instanceof List<?> elements)) {
            return canonical;
        }
        for (Object entry : elements) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> element = (Map<String, Object>) raw;
            Object column = element.get("column");
            Object name = element.get("name");
            if (name != null) {
                canonical.putIfAbsent(name.toString().toLowerCase(Locale.ROOT),
                        column != null ? column.toString() : name.toString());
            }
            if (column != null) {
                canonical.put(column.toString().toLowerCase(Locale.ROOT), column.toString());
            }
        }
        return canonical;
    }

    /**
     * 보이지 않는 컬럼을 뺀 manifest — 에이전트에게 어휘를 내주는 표면들이 이것을 본다. 가린 컬럼을
     * 본문에 쓰는 expression 과 join edge 도 함께 빠진다.
     *
     * <p>뺄 것이 없으면 <b>받은 인스턴스를 그대로</b> 돌려준다(로더 인스턴스 캐시의 참조 동일성).
     * <b>제한이 걸려 있다는 사실은 안 가린다</b> — 규칙 목록은 그대로라 {@code GetTableSchema} 의 규칙 표시가
     * 그것을 계속 알린다. 사실까지 숨기면 "그런 컬럼 없음" 을 자기 SQL 탓으로 읽는 루프가 돌아온다.
     */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> withNarrowedColumns(Map<String, Object> manifest,
                                                          RequestAttributes attributes) {
        Map<String, Set<String>> visibleByTable = visibleByTable(manifest, attributes);
        if (visibleByTable.isEmpty()) {
            return manifest;
        }
        List<Object> narrowedTables = new ArrayList<>();
        Set<String> hiddenTokens = new LinkedHashSet<>();
        boolean changed = false;
        for (Object entry : (List<Object>) manifest.get("semantic_tables")) {
            Map<String, Object> model = entry instanceof Map<?, ?> raw
                    ? (Map<String, Object>) raw : null;
            Object name = model == null ? null : model.get("name");
            Set<String> visible = name == null ? null : visibleByTable.get(name.toString());
            if (visible == null || !(model.get("columns") instanceof List<?> elements)) {
                narrowedTables.add(entry);
                continue;
            }
            List<Object> kept = new ArrayList<>();
            for (Object element : elements) {
                if (isVisible(element, visible)) {
                    kept.add(element);
                } else {
                    addIdentifiers(element, hiddenTokens);
                }
            }
            if (kept.size() == elements.size()) {
                narrowedTables.add(entry);
                continue;
            }
            Map<String, Object> narrowed = new LinkedHashMap<>(model);
            narrowed.put("columns", kept);
            narrowedTables.add(narrowed);
            changed = true;
        }
        if (!changed) {
            return manifest;
        }
        Map<String, Object> out = new LinkedHashMap<>(manifest);
        out.put("semantic_tables", narrowedTables);
        // 가린 컬럼을 쓰는 expression·join edge 가 남으면 응답 columns 에 없는 이름을 agent 가 inline 해 셰이핑
        // 거부로 turn 을 헛돈다. 남는 어휘(보이는 컬럼·semantic table·물리 테이블 이름)와 겹치는 이름은 판정에서
        // 뺀다 — 그 이름으로 걸면 보이는 컬럼을 쓰는 expression·join 까지 사라진다. 빠뜨린 것은 실행 전 판정이 막는다.
        hiddenTokens.removeAll(remainingIdentifiers(narrowedTables));
        if (hiddenTokens.isEmpty()) {
            return out;
        }
        if (manifest.get("expressions") instanceof List<?> expressions) {
            out.put("expressions", withoutReferencing(expressions, hiddenTokens));
        }
        if (manifest.get("join_graph") instanceof Map<?, ?> joinGraph
                && joinGraph.get("edges") instanceof List<?> edges) {
            Map<String, Object> graph = new LinkedHashMap<>((Map<String, Object>) joinGraph);
            graph.put("edges", withoutReferencing(edges, hiddenTokens));
            out.put("join_graph", graph);
        }
        return out;
    }

    private static List<Object> withoutReferencing(List<?> items, Set<String> tokens) {
        List<Object> kept = new ArrayList<>(items.size());
        for (Object item : items) {
            if (!referencesAny(item, tokens)) {
                kept.add(item);
            }
        }
        return kept;
    }

    private static void addIdentifiers(Object element, Set<String> into) {
        if (!(element instanceof Map<?, ?> map)) {
            return;
        }
        for (Object identifier : new Object[] {map.get("name"), map.get("column")}) {
            if (identifier != null && !identifier.toString().isBlank()) {
                into.add(identifier.toString().toLowerCase(Locale.ROOT));
            }
        }
    }

    private static Set<String> remainingIdentifiers(List<Object> tables) {
        Set<String> remaining = new LinkedHashSet<>();
        for (Object entry : tables) {
            if (!(entry instanceof Map<?, ?> table)) {
                continue;
            }
            if (table.get("name") != null) {
                remaining.add(table.get("name").toString().toLowerCase(Locale.ROOT));
            }
            if (table.get("node_relation") instanceof Map<?, ?> relation && relation.get("alias") != null) {
                remaining.add(relation.get("alias").toString().toLowerCase(Locale.ROOT));
            }
            if (table.get("columns") instanceof List<?> columns) {
                for (Object column : columns) {
                    addIdentifiers(column, remaining);
                }
            }
        }
        return remaining;
    }

    private static boolean referencesAny(Object expression, Set<String> tokens) {
        if (!(expression instanceof Map<?, ?> map) || map.get("expr") == null) {
            return false;
        }
        String body = map.get("expr").toString();
        for (String token : tokens) {
            if (SemanticSchemaBuilder.tokenPresent(body, token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isVisible(Object element, Set<String> visible) {
        if (!(element instanceof Map<?, ?> map)) {
            return true;
        }
        Object name = map.get("name");
        Object column = map.get("column");
        return (name != null && visible.contains(name.toString().toLowerCase(Locale.ROOT)))
                || (column != null && visible.contains(column.toString().toLowerCase(Locale.ROOT)));
    }
}

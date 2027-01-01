package com.daquv.quvi.service.nl2sql;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.agent.nl2sql.SemanticExposure;
import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher;
import com.daquv.quvi.service.sl.retrieval.TableRetrievalApplier;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * 분석 근거 — 한 SQL 항목에 대해, 이번 turn 에 agent 가 Semantic Layer 에서 받은 후보와 그중 그 SQL 이 실제로
 * 쓴 것. 표시 전용 파생이라 결정적이고 LLM 을 부르지 않으며, 점수를 싣지 않는다 — Retrieval 점수에는
 * 눈금이 없어 사람이 확신도로 읽으면 그 자체가 오독이다. 순위만 싣는다.
 */
@Slf4j
public final class AnalysisEvidence {

    // 후보로만 남은 Semantic Table 은 이만큼까지 싣고 나머지는 수만 센다. SCHEMA_LINKING 가 없는 Agent 는 좁히지 않은
    // 전체가 후보라 수백 줄이 답마다 저장된다 — 그 줄들이 말하는 것은 "전체가 후보였다" 하나다. 항목 기준 건수가 읽는
    // 기록에는 이름으로 모두 남긴다(forRecord).
    static final int MAX_OFFERED_ONLY = 30;

    private AnalysisEvidence() {
    }

    /**
     * @param selectedTables  schemaLinking 이 고른 semantic table. null·빈 목록이면 고르는 단계가 없었다.
     * @param referencedTables 그 SQL 이 짚은 semantic table. null 이면 분석하지 못했다 — 사용 여부를 싣지 않는다.
     * @param referencedColumns semantic table → 그 SQL 이 짚은 column
     * @param columnLabels    column → Column Label (없으면 column 그대로 보인다)
     * @param dialect         authoredSql 의 방언 — Expression·Join 이 SQL 에 들었는지 대조하는 파서가 쓴다
     */
    public static ObjectNode build(SemanticExposure exposure, List<String> selectedTables,
            List<String> referencedTables, Map<String, List<String>> referencedColumns,
            Map<String, String> columnLabels, String authoredSql, String dialect) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        TableRetrievalApplier.Narrowing narrowing = exposure.narrowing();
        boolean selection = selectedTables != null && !selectedTables.isEmpty();
        out.put("narrowed", narrowing != null);
        out.put("selection", selection);
        out.set("tables", models(out, exposure, narrowing, selectedTables, referencedTables,
                referencedColumns, columnLabels));
        appendSqlFragments(out, exposure, authoredSql, dialect);
        return out;
    }

    private static ArrayNode models(ObjectNode evidence, SemanticExposure exposure,
            TableRetrievalApplier.Narrowing narrowing,
            List<String> selectedTables, List<String> referencedTables,
            Map<String, List<String>> referencedColumns, Map<String, String> columnLabels) {
        // 이름 대조는 대소문자를 접는다 — 분석기의 references 는 SQL 에 적힌 철자를 따른다.
        Map<String, String> used = new LinkedHashMap<>();
        if (referencedTables != null) {
            referencedTables.forEach(m -> used.put(key(m), m));
        }
        Set<String> selected = keys(selectedTables);
        Set<String> lookedUp = keys(exposure.lookedUpTables());
        Map<String, String> descriptions = exposure.tableDescriptions();
        Map<String, List<String>> columnsByTable = new LinkedHashMap<>();
        if (referencedColumns != null) {
            referencedColumns.forEach((model, cols) -> columnsByTable.put(key(model), cols));
        }

        // 닫힌 Semantic Table 은 후보로도 찾아 읽은 것으로도 싣지 않는다 — 근거는 chat 화면과 모든 응답 표면에 나간다.
        // 좁히기가 앞에서 빼지만, 기록 경로 하나를 빠뜨리면 이름이 그대로 실리므로 여기서 한 번 더 거른다.
        Set<String> denied = keys(new ArrayList<>(exposure.deniedTables()));

        // 후보 → 직접 찾아 읽은 것 → 후보 밖에서 쓴 것 순서. 같은 이름은 처음 자리 하나다.
        Map<String, String> names = new LinkedHashMap<>();
        exposure.offeredTables().stream().filter(n -> !denied.contains(key(n)))
                .forEach(n -> names.putIfAbsent(key(n), n));
        exposure.lookedUpTables().stream().filter(n -> !denied.contains(key(n)))
                .forEach(n -> names.putIfAbsent(key(n), n));
        used.forEach(names::putIfAbsent);

        Set<String> offered = keys(exposure.offeredTables());
        offered.removeAll(denied);
        ArrayNode out = JsonMappers.DEFAULT.createArrayNode();
        int offeredOnly = 0;
        for (Map.Entry<String, String> e : names.entrySet()) {
            String k = e.getKey();
            String name = e.getValue();
            boolean plain = !used.containsKey(k) && !selected.contains(k) && !lookedUp.contains(k);
            if (plain && ++offeredOnly > MAX_OFFERED_ONLY) {
                continue;
            }
            ObjectNode m = out.addObject();
            m.put("name", name);
            String description = descriptions.get(name);
            if (description != null) {
                m.put("description", description);
            }
            putNarrowing(m, narrowing, name, denied);
            m.put("offered", offered.contains(k));
            if (lookedUp.contains(k)) {
                m.put("looked_up", true);
            }
            m.put("selected", selected.contains(k));
            if (referencedTables != null) {
                boolean isUsed = used.containsKey(k);
                m.put("used", isUsed);
                List<String> cols = columnsByTable.get(k);
                if (isUsed && cols != null && !cols.isEmpty()) {
                    ArrayNode arr = m.putArray("columns");
                    for (String col : cols) {
                        ObjectNode c = arr.addObject();
                        c.put("column", col);
                        String label = columnLabels == null ? null : columnLabels.get(col);
                        if (label != null && !label.isBlank()) {
                            c.put("label", label);
                        }
                    }
                }
            }
        }
        if (offeredOnly > MAX_OFFERED_ONLY) {
            evidence.put("tables_omitted", offeredOnly - MAX_OFFERED_ONLY);
        }
        return out;
    }

    private static void putNarrowing(ObjectNode m, TableRetrievalApplier.Narrowing narrowing, String name,
            Set<String> denied) {
        if (narrowing == null) {
            return;
        }
        Integer rank = narrowing.seedRanks().get(name);
        if (rank != null) {
            m.put("rank", rank);
        }
        String from = narrowing.neighborOf().get(name);
        if (from != null && !denied.contains(key(from))) {
            m.put("joined_from", from);
        }
    }

    /**
     * 분석 근거 기록에 남길 모습 — 상한 너머라 수만 센 후보 Semantic Table 을 이름으로 되살린 사본. 항목 기준 건수는
     * 기록의 tag 와 표로 후보를 세서, 되살리지 않으면 그 turn 에 후보였던 것이 후보로 세지지 않는다. 설명은 싣지 않는다 —
     * 기록은 화면에 그리지 않는다.
     *
     * <p>{@code evidence} 는 같은 {@code exposure} 로 {@link #build} 한 것이어야 한다. 넘친 것이 없으면 그대로 돌려준다.
     */
    public static JsonNode forRecord(JsonNode evidence, SemanticExposure exposure) {
        if (evidence == null || exposure == null || evidence.path("tables_omitted").asInt(0) <= 0
                || !(evidence.get("tables") instanceof ArrayNode shown)) {
            return evidence;
        }
        ObjectNode copy = (ObjectNode) evidence.deepCopy();
        ArrayNode tables = (ArrayNode) copy.get("tables");
        // 사용 여부를 싣지 않은 근거(분석하지 못한 SQL)에는 되살린 것에도 싣지 않는다 — build 는 표마다 같이 싣거나 같이 뺀다.
        boolean usedKnown = !shown.isEmpty() && shown.get(0).has("used");
        Set<String> present = new LinkedHashSet<>();
        shown.forEach(m -> present.add(key(m.path("name").asText())));
        Set<String> denied = keys(new ArrayList<>(exposure.deniedTables()));
        TableRetrievalApplier.Narrowing narrowing = exposure.narrowing();
        // 근거에 없는 후보는 모두 후보로만 남은 것이다 — 조회·선택·사용된 것은 상한과 상관없이 근거에 실린다.
        for (String name : exposure.offeredTables()) {
            String k = key(name);
            if (denied.contains(k) || !present.add(k)) {
                continue;
            }
            ObjectNode m = tables.addObject();
            m.put("name", name);
            putNarrowing(m, narrowing, name, denied);
            m.put("offered", true);
            m.put("selected", false);
            if (usedKnown) {
                m.put("used", false);
            }
        }
        copy.remove("tables_omitted");
        return copy;
    }

    /** Expression·Join 이 SQL 에 들었는지는 등록 본문과 SQL 의 구조 대조다(Gold 의 기대 expression 과 같은 판정기). */
    private static void appendSqlFragments(ObjectNode out, SemanticExposure exposure, String authoredSql,
            String dialect) {
        Map<String, SemanticExposure.Offered> expressions = exposure.expressions();
        Map<String, SemanticExposure.Offered> joins = exposure.joins();
        List<String> bodies = new ArrayList<>(expressions.keySet());
        bodies.addAll(joins.keySet());
        Set<Long> matched = Set.of();
        Set<Long> skipped = Set.of();
        Set<String> called = Set.of();
        boolean matchable = authoredSql != null && !authoredSql.isBlank() && !bodies.isEmpty()
                && dialect != null && Dialect.supports(dialect);
        if (matchable) {
            List<ExpressionMatcher.ExpressionCandidate> candidates = new ArrayList<>(bodies.size());
            for (int i = 0; i < bodies.size(); i++) {
                candidates.add(new ExpressionMatcher.ExpressionCandidate(i, bodies.get(i)));
            }
            try {
                // agent 는 table·column 을 physical 이름으로도 쓴다 — 등록 본문과 이름을 접어 맞추지 않으면 쓴 조각이 안 쓴 것으로 보인다.
                ExpressionMatcher.MatchExpressionsResult result =
                        ExpressionMatcher.match(authoredSql, dialect, candidates, exposure.names().fold());
                if (result.error() != null) {
                    matchable = false;
                } else {
                    matched = new LinkedHashSet<>(result.matchedIds());
                    skipped = new LinkedHashSet<>(result.skippedExpressionIds());
                    called = calledNames(authoredSql, dialect, exposure);
                }
            } catch (Exception e) {
                log.warn("분석 근거 Expression 대조 실패 (non-fatal): {}", e.toString());
                matchable = false;
            }
        }
        // 대조하지 못했으면 사용 여부를 싣지 않는다 — "안 썼다" 로 보이면 거짓이다. 본문을 못 읽어 대조에서 빠진 하나도 같다.
        out.put("fragments_matched", matchable || bodies.isEmpty());
        // Expression 단계는 semantic table 단계와 따로 좁힌다 — "narrowed" 는 semantic table 단계의 것이라 이것을 말하지 않는다.
        out.put("expressions_narrowed", expressions.values().stream().anyMatch(o -> !o.notNarrowed()));
        ArrayNode exprArr = out.putArray("expressions");
        Map<String, String> names = exposure.expressionNames();
        int i = 0;
        for (Map.Entry<String, SemanticExposure.Offered> e : expressions.entrySet()) {
            Boolean used = matchable && !skipped.contains((long) i) ? matched.contains((long) i) : null;
            if (matchable && called.contains(key(names.get(e.getKey())))) {
                used = true;
            }
            fragment(exprArr, e.getKey(), e.getValue(), used, true);
            i++;
        }
        ArrayNode joinArr = out.putArray("joins");
        for (Map.Entry<String, SemanticExposure.Offered> e : joins.entrySet()) {
            fragment(joinArr, e.getKey(), e.getValue(), matchable && !skipped.contains((long) i) ? matched.contains((long) i) : null, false);
            i++;
        }
    }

    /**
     * SQL 이 {@code EXPRESSION('name')} 으로 부른 Expression 의 이름(소문자) — 불린 본문이 다시 부른 것까지. 구조 대조기는 쓴
     * 문장을 읽어 호출을 그 본문으로 보지 못한다(실행만 호출을 본문으로 편다). 안쪽 호출은 agent 가 받은 본문으로만 따라간다.
     */
    private static Set<String> calledNames(String sql, String dialect, SemanticExposure exposure) {
        Set<String> called = new LinkedHashSet<>();
        if (!ExpressionCallGraph.mayCall(sql)) {
            return called;
        }
        Deque<String> pending = new ArrayDeque<>();
        try {
            for (ExpressionCalls.Call call : ExpressionCalls.find(SqlAst.parseOne(sql, Dialect.of(dialect)))) {
                if (call.name() != null && called.add(key(call.name()))) {
                    pending.add(key(call.name()));
                }
            }
        } catch (RuntimeException e) {
            return called;
        }
        Map<String, String> bodies = new LinkedHashMap<>();
        exposure.expressionNames().forEach((body, name) -> bodies.putIfAbsent(key(name), body));
        Map<String, String> bodyDialects = exposure.expressionDialects();
        while (!pending.isEmpty()) {
            String body = bodies.get(pending.poll());
            if (body == null) {
                continue;
            }
            String bodyDialect = bodyDialects.getOrDefault(body, dialect);
            for (String inner : ExpressionCallGraph.calledNames(body,
                    Dialect.of(Dialect.supports(bodyDialect) ? bodyDialect : dialect))) {
                if (called.add(inner)) {
                    pending.add(inner);
                }
            }
        }
        return called;
    }

    private static void fragment(ArrayNode into, String expr, SemanticExposure.Offered offered, Boolean used,
            boolean narrowable) {
        ObjectNode f = into.addObject();
        f.put("expr", expr);
        if (offered.description() != null && !offered.description().isBlank()) {
            f.put("description", offered.description());
        }
        if (offered.rank() != null) {
            f.put("rank", offered.rank());
        }
        if (offered.linked()) {
            f.put("linked", true);
        }
        if (narrowable && offered.notNarrowed()) {
            f.put("not_narrowed", true);
        }
        if (used != null) {
            f.put("used", used);
        }
    }

    private static Set<String> keys(List<String> names) {
        Set<String> out = new LinkedHashSet<>();
        if (names != null) {
            names.forEach(n -> out.add(key(n)));
        }
        return out;
    }

    private static String key(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }
}

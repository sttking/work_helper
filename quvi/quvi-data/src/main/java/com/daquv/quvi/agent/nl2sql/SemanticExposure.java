package com.daquv.quvi.agent.nl2sql;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetrievalApplier;
import com.daquv.quvi.service.sl.retrieval.TableRetrievalApplier;

/**
 * 이번 turn 에 agent 가 Semantic Layer 에서 받아 본 것 — 분석 근거의 입력. 영속하지 않는다: 재개하면
 * schemaLinking 과 프롬프트 조립이 다시 돌며 다시 채운다. 같은 이름을 다시 기록해도 한 번만 남는다.
 */
public class SemanticExposure {

    /**
     * @param rank        Retrieval 이 좁혔을 때의 순위(1부터). 좁히지 않았으면 null.
     * @param notNarrowed 이것을 실은 기록이 좁히지 않았다 — 그 묶음의 Expression 이 모두 후보였다. 한 turn 에 좁힌 기록과
     *                    좁히지 않은 기록(작은 묶음의 GetTableSchema)이 섞이므로 단계가 아니라 항목마다 단다. Join 은
     *                    좁히는 단계가 없어 늘 true 다
     * @param linked      Expression Linking 이 골랐다 — 판정은 순위를 매기지 않으므로 {@code rank} 는 null 이다
     */
    public record Offered(String description, Integer rank, boolean notNarrowed, boolean linked) {
    }

    /** agent 가 받은 Semantic Layer 열 하나의 뜻 — 둘 다 null 일 수 있다. */
    public record ColumnMeaning(String label, String description) {
    }

    private TableRetrievalApplier.Narrowing narrowing;
    private final Set<String> offeredTables = new LinkedHashSet<>();
    private final Set<String> lookedUpTables = new LinkedHashSet<>();
    private final Map<String, String> tableDescriptions = new LinkedHashMap<>();
    private final Map<String, Offered> expressions = new LinkedHashMap<>();
    private final Map<String, Offered> joins = new LinkedHashMap<>();
    private final Set<String> deniedTables = new LinkedHashSet<>();
    // semantic table 이름 → semantic column 이름 → 뜻. LABEL 노드가 SQL 이 짚은 열의 뜻을 여기서 꺼낸다.
    private final Map<String, Map<String, ColumnMeaning>> columnMeanings = new LinkedHashMap<>();
    // expr 본문 → 이름. SQL 에 본문을 그대로 쓰면 이름이 SQL 에서 사라진다.
    private final Map<String, String> expressionNames = new LinkedHashMap<>();
    // expr 본문 → 그 본문을 실은 묶음의 dialect. 본문은 그 dialect 로 쓰인 조각이라 그 dialect 로 읽어야 SQL 과 대조된다.
    private final Map<String, String> expressionDialects = new LinkedHashMap<>();
    // agent 에게 건넨 table 들의 semantic·physical 이름 — agent 가 어느 쪽으로 써도 Expression·Join 사용을 같게 판정한다.
    private SemanticNames names = SemanticNames.EMPTY;

    /** @param narrowing null 이면 좁히지 않았다 — 전체가 곧 후보다. */
    public synchronized void recordNarrowing(TableRetrievalApplier.Narrowing narrowing) {
        this.narrowing = narrowing;
    }

    /** agent 에게 목록·스키마로 건넨 semantic table. */
    public synchronized void recordOfferedTables(List<String> names) {
        if (names != null) {
            offeredTables.addAll(names);
        }
    }

    public synchronized void recordTableDescriptions(Map<String, Object> manifest, Iterable<String> names) {
        if (manifest == null || names == null) {
            return;
        }
        Set<String> wanted = new LinkedHashSet<>();
        names.forEach(wanted::add);
        if (!(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return;
        }
        for (Object entry : semanticTables) {
            if (entry instanceof Map<?, ?> semanticTable && semanticTable.get("name") instanceof String name
                    && wanted.contains(name) && semanticTable.get("description") instanceof String d && !d.isBlank()) {
                tableDescriptions.put(name, d);
            }
        }
    }

    /** {@code manifest} 는 agent 에게 건넨 것(Access Rule 로 가린 뒤)이어야 한다 — 가린 열의 뜻이 새면 안 된다. */
    public synchronized void recordColumnMeanings(Map<String, Object> manifest, Iterable<String> names) {
        if (manifest == null || names == null) {
            return;
        }
        Set<String> wanted = new LinkedHashSet<>();
        names.forEach(wanted::add);
        if (!(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return;
        }
        for (Object entry : semanticTables) {
            if (!(entry instanceof Map<?, ?> semanticTable) || !(semanticTable.get("name") instanceof String name)
                    || !wanted.contains(name) || !(semanticTable.get("columns") instanceof List<?> semanticColumns)) {
                continue;
            }
            Map<String, ColumnMeaning> meanings = columnMeanings.computeIfAbsent(name, k -> new LinkedHashMap<>());
            for (Object columnEntry : semanticColumns) {
                if (columnEntry instanceof Map<?, ?> semanticColumn
                        && semanticColumn.get("name") instanceof String semanticColumnName) {
                    meanings.put(semanticColumnName, new ColumnMeaning(textOrNull(semanticColumn.get("label")),
                            textOrNull(semanticColumn.get("description"))));
                }
            }
        }
    }

    /** {@code manifest} 는 agent 에게 건넨 것이어야 한다 — 가린 table·열의 physical 이름은 접기에도 들지 않는다. */
    public synchronized void recordNames(Map<String, Object> manifest, Collection<String> names) {
        if (manifest == null || names == null) {
            return;
        }
        this.names = this.names.plus(SemanticNames.of(manifest).only(names));
    }

    private static String textOrNull(Object value) {
        return value instanceof String s && !s.isBlank() ? s : null;
    }

    /**
     * 프롬프트·GetTableSchema 응답에 실린 Expression·Join. 좁힘이 끝난 뒤의 스키마여야 한다 — agent 가
     * 실제로 본 것만 후보다.
     *
     * @param rankedExpressions lexical 검색이 남긴 expression 의 {@code expr} 순위 순. 좁히지 않았으면 빈 목록.
     */
    public void recordSchema(Map<String, Object> schema, List<String> rankedExpressions) {
        recordSchema(schema, new ExpressionRetrievalApplier.Kept(rankedExpressions, false));
    }

    /** @param kept null 이면 좁히지 않았다 */
    public synchronized void recordSchema(Map<String, Object> schema, ExpressionRetrievalApplier.Kept kept) {
        ExpressionRetrievalApplier.Kept retrieved = kept == null ? ExpressionRetrievalApplier.Kept.NONE : kept;
        for (Map<String, Object> group : SemanticSchemaBuilder.groupsOf(schema)) {
            collect(group.get("expressions"), expressions, retrieved);
            if (group.get("expressions") instanceof List<?> list) {
                for (Object item : list) {
                    if (item instanceof Map<?, ?> m && m.get("expr") instanceof String expr && !expr.isBlank()
                            && m.get("name") instanceof String name && !name.isBlank()) {
                        expressionNames.putIfAbsent(expr, name);
                        if (group.get("dialect") instanceof String dialect && !dialect.isBlank()) {
                            expressionDialects.putIfAbsent(expr, dialect);
                        }
                    }
                }
            }
            collect(group.get("joins"), joins, ExpressionRetrievalApplier.Kept.NONE);
        }
    }

    /** 이번 요청자에게 닫힌 semantic table — 분석 근거는 어느 경로로 기록됐든 이 이름을 후보로 싣지 않는다. */
    public synchronized void recordDenied(Collection<String> names) {
        if (names != null) {
            deniedTables.addAll(names);
        }
    }

    /** agent 가 GetTableSchema 로 직접 찾아 읽은 semantic table. */
    public synchronized void recordLookup(List<String> names) {
        if (names != null) {
            lookedUpTables.addAll(names);
        }
    }

    private static void collect(Object items, Map<String, Offered> into, ExpressionRetrievalApplier.Kept kept) {
        if (!(items instanceof List<?> list)) {
            return;
        }
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m) || !(m.get("expr") instanceof String expr) || expr.isBlank()) {
                continue;
            }
            int at = kept.exprs().indexOf(expr);
            String description = m.get("description") instanceof String d ? d : null;
            Offered previous = into.get(expr);
            // 처음 본 이유를 지킨다 — GetTableSchema 가 같은 expression 을 다른 질의 순위로 다시 실어도
            // 프롬프트에 오른 자리가 그 후보의 자리다.
            boolean earlier = previous != null && (previous.rank() != null || previous.linked());
            // Expression Linking 이 남긴 목록은 묶음 순서다 — 그 자리를 순위로 적으면 없는 사실이 된다.
            Integer rank = earlier ? previous.rank() : !kept.linked() && at >= 0 ? Integer.valueOf(at + 1) : null;
            boolean linked = earlier ? previous.linked() : kept.linked() && at >= 0;
            boolean notNarrowed = rank == null && !linked
                    && (kept.exprs().isEmpty() || previous != null && previous.notNarrowed());
            into.put(expr, new Offered(description, rank, notNarrowed, linked));
        }
    }

    public synchronized TableRetrievalApplier.Narrowing narrowing() {
        return narrowing;
    }

    public synchronized List<String> offeredTables() {
        return List.copyOf(offeredTables);
    }

    public synchronized List<String> lookedUpTables() {
        return List.copyOf(lookedUpTables);
    }

    public synchronized Set<String> deniedTables() {
        return Set.copyOf(deniedTables);
    }

    /** 읽기 전용 사본 — 안쪽 맵까지. */
    public synchronized Map<String, Map<String, ColumnMeaning>> columnMeanings() {
        Map<String, Map<String, ColumnMeaning>> copy = new LinkedHashMap<>();
        columnMeanings.forEach((semanticTableName, meanings) -> copy.put(semanticTableName, Map.copyOf(meanings)));
        return copy;
    }

    public synchronized Map<String, String> expressionNames() {
        return new LinkedHashMap<>(expressionNames);
    }

    /** 묶음이 dialect 를 싣지 않은 본문은 없다. */
    public synchronized Map<String, String> expressionDialects() {
        return new LinkedHashMap<>(expressionDialects);
    }

    public synchronized Map<String, String> tableDescriptions() {
        return Map.copyOf(tableDescriptions);
    }

    public synchronized Map<String, Offered> expressions() {
        return new LinkedHashMap<>(expressions);
    }

    public synchronized Map<String, Offered> joins() {
        return new LinkedHashMap<>(joins);
    }

    public synchronized SemanticNames names() {
        return names;
    }
}

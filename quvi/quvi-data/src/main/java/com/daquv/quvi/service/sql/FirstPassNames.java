package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sql.analyze.ClauseBreakdown;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 1차 분석(참조·절별 분해)의 table·column 이름을 semantic 이름으로 접는다 — agent 가 physical 이름으로 쓴 문장과
 * semantic 이름으로 쓴 문장이 같은 참조·분해를 남기게 한다.
 *
 * <p>소비자(Column Label 의 뜻과 서명, 분석 근거의 사용 여부, 질문 묶음, 분해의 소속 table 라벨)는 전부 semantic
 * 이름 하나만 안다. 정해지지 않는 이름(모호하거나 Semantic Layer 밖)은 쓴 그대로 둔다.
 *
 * <p>⛔ 결과 header 의 이름({@code metrics[].name}, {@code from_select} 항목의 {@code column})과 원문 조각
 * ({@code raw_sql})은 바꾸지 않는다 — header 는 쓴 이름 그대로이고, 라벨이 그 이름으로 짝지어진다.
 */
public final class FirstPassNames {

    private FirstPassNames() {
    }

    /** @param sourceId 문장이 도는 소스. 모르면 {@code null} */
    public static SqlReferences.References references(SqlReferences.References refs, SemanticNames names,
                                                      Long sourceId) {
        if (refs == null || names == null || names.isEmpty()) {
            return refs;
        }
        Set<String> tables = new TreeSet<>();
        for (SqlReferences.TableName t : refs.writtenTables()) {
            tables.add(orSelf(names.tableAt(t.schema(), t.name(), sourceId), t.name()));
        }
        SqlReferences.TableName single = refs.writtenTables().size() == 1 ? refs.writtenTables().get(0) : null;
        String only = single != null ? names.tableAt(single.schema(), single.name(), sourceId) : null;
        List<SqlReferences.ColumnRef> columns = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (SqlReferences.ColumnRef c : refs.columns()) {
            String table = c.table();
            String column = c.column();
            if (column != null) {
                String model = table != null ? names.tableAt(c.schema(), table, sourceId) : null;
                if (model != null) {
                    table = model;
                    column = orSelf(names.column(model, column), column);
                } else if (table == null && c.freeQualifier() == null) {
                    // 소속을 안 쓴 column — columnsByTable 이 단일 table 질의를 그 table 것으로 치는 것과 같은 판단이다.
                    String folded = only != null ? names.column(only, column) : names.columnAmong(tables, column);
                    column = orSelf(folded, column);
                }
            }
            add(columns, seen, new SqlReferences.ColumnRef(table, column, c.freeQualifier()));
        }
        List<SqlReferences.UnqualifiedColumn> unqualified = new ArrayList<>();
        for (SqlReferences.UnqualifiedColumn u : refs.unqualified()) {
            Set<SqlReferences.TableName> candidates = new LinkedHashSet<>();
            Set<String> holders = new LinkedHashSet<>();
            for (SqlReferences.TableName t : u.tables()) {
                String model = names.tableAt(t.schema(), t.name(), sourceId);
                candidates.add(model != null ? new SqlReferences.TableName(null, model) : t);
                if (model != null && names.column(model, u.column()) != null) {
                    holders.add(model);
                }
            }
            // 소속을 안 쓴 column 은 그것을 쓴 scope 의 semantic table 중 그 이름을 가진 하나의 것이다 — 둘 이상이
            // 가졌다면 DB 가 모호하다고 거절했을 문장이다. 하나로 못 가리면 뺀다: 고르면 다른 table 의 뜻이 붙는다.
            if (holders.size() == 1) {
                String model = holders.iterator().next();
                String column = names.column(model, u.column());
                add(columns, seen, new SqlReferences.ColumnRef(model, column, null));
                unqualified.add(new SqlReferences.UnqualifiedColumn(column,
                        List.of(new SqlReferences.TableName(null, model))));
            } else {
                unqualified.add(new SqlReferences.UnqualifiedColumn(u.column(), new ArrayList<>(candidates)));
            }
        }
        return new SqlReferences.References(columns, new ArrayList<>(tables), refs.bareNames(), unqualified);
    }

    private static void add(List<SqlReferences.ColumnRef> columns, Set<String> seen, SqlReferences.ColumnRef ref) {
        if (seen.add(ref.table() + "\t" + ref.column() + "\t" + ref.freeQualifier())) {
            columns.add(ref);
        }
    }

    /**
     * 분해를 제자리에서 고친다(호출마다 새 트리라 공유되지 않는다).
     *
     * @param breakdown        소속 table 에 붙여 쓴 schema({@link ClauseBreakdown#SOURCE_SCHEMA})를 품은 것. 접으면서 뺀다
     * @param referencedTables 이미 접은 참조 table — 소속을 모르는 column 을 하나로 정할 때 쓴다
     */
    public static JsonNode breakdown(JsonNode breakdown, SemanticNames names, Long sourceId,
                                     Collection<String> referencedTables) {
        if (breakdown == null || names == null || names.isEmpty()) {
            return breakdown;
        }
        walk(breakdown, names, sourceId, referencedTables == null ? List.of() : referencedTables);
        return breakdown;
    }

    private static void walk(JsonNode node, SemanticNames names, Long sourceId, Collection<String> tables) {
        if (node instanceof ArrayNode array) {
            array.forEach(child -> walk(child, names, sourceId, tables));
            return;
        }
        if (!(node instanceof ObjectNode entry)) {
            return;
        }
        foldEntry(entry, names, sourceId, tables);
        entry.properties().forEach(field -> walk(field.getValue(), names, sourceId, tables));
    }

    private static void foldEntry(ObjectNode entry, SemanticNames names, Long sourceId, Collection<String> tables) {
        String sourceTable = text(entry, "source_table");
        JsonNode sourceSchema = entry.remove(ClauseBreakdown.SOURCE_SCHEMA);
        String model = names.tableAt(sourceSchema == null ? null : sourceSchema.asText(), sourceTable, sourceId);
        if (model != null) {
            entry.put("source_table", model);
            // 한정자가 소속 table 의 이름 그 자체면 같이 접는다 — 별칭(o.amount)은 그 문장 안에서만 뜻이 있어 쓴 그대로 둔다.
            String qualifier = text(entry, "table");
            if (qualifier != null && qualifier.equalsIgnoreCase(sourceTable)) {
                entry.put("table", model);
            }
        }
        String sourceColumn = text(entry, "source_column");
        if (sourceColumn != null) {
            String folded = model != null ? names.column(model, sourceColumn) : names.columnAmong(tables, sourceColumn);
            if (folded != null) {
                entry.put("source_column", folded);
            }
        }
        boolean metric = entry.has("aggregated");
        if (metric) {
            // header 이름은 그대로 두고, 그것이 column 이면 원 column 을 semantic 이름으로 곁에 싣는다 — 묶음 키와 서명이
            // 원 column 을 header 보다 먼저 읽는다.
            String name = text(entry, "name");
            if (sourceColumn == null && name != null && !entry.path("aggregated").asBoolean(false)) {
                String folded = model != null ? names.column(model, name) : names.columnAmong(tables, name);
                if (folded != null && !folded.equals(name)) {
                    entry.put("source_column", folded);
                }
            }
        } else if (sourceColumn == null && !entry.path("from_select").asBoolean(false)) {
            // source_column 이 있으면 column 은 파생 테이블이 지은 이름이라 그 table 의 column 이 아니다.
            String column = text(entry, "column");
            if (column != null) {
                String folded = model != null ? names.column(model, column) : names.columnAmong(tables, column);
                if (folded != null) {
                    entry.put("column", folded);
                }
            }
        }
        if (entry.get("expr_cols") instanceof ArrayNode exprCols) {
            for (int i = 0; i < exprCols.size(); i++) {
                String folded = names.columnAmong(tables, exprCols.get(i).asText(null));
                if (folded != null) {
                    exprCols.set(i, TextNode.valueOf(folded));
                }
            }
        }
    }

    private static String text(JsonNode entry, String field) {
        JsonNode value = entry.get(field);
        return value == null || value.isNull() || !value.isTextual() ? null : value.asText();
    }

    private static String orSelf(String folded, String written) {
        return folded != null ? folded : written;
    }
}

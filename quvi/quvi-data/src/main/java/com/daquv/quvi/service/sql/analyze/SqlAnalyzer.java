package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sql.analyze.ComparisonSites.Site;
import com.daquv.quvi.service.sql.analyze.SemanticRewrite.Applied;
import com.daquv.quvi.service.sql.analyze.SqlReferences.References;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.Multiset;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Window;
import com.daquv.quvi.sqlast.exp.With;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * SQL 한 건을 읽고 그 위의 파생을 한 번에 낸다 — 참조 · 문법 특징 · SL 치환 · 비교 자리 ·
 * 별칭 되짚기 · 절 분해.
 *
 * <p>조각을 한 자리에서 조립하는 이유는 <b>어느 트리를 기준으로 보는지가 조각마다 다르기</b>
 * 때문이다. 그 선택이 결과를 가르므로 여기 한 곳에 모아 둔다:
 * <ul>
 *   <li><b>참조·절 분해</b>는 <b>원문</b> 기준이다 — agent 가 쓴 semantic 이름이 남아 있어야
 *       호출자의 SL 라벨 조회와 키가 맞는다.</li>
 *   <li><b>비교 자리·별칭 되짚기</b>는 <b>실행될 문장</b> 기준이다 — Masking 과 역매핑이 실제로
 *       DB 에 나가는 이름을 봐야 한다.</li>
 * </ul>
 */
@Slf4j
public final class SqlAnalyzer {

    private SqlAnalyzer() {
    }

    /**
     * @param valid                읽을 수 없는 SQL 이면 {@code false} — 나머지 필드는 비어 있다
     * @param clauseBreakdown      {@link ClauseBreakdown#SOURCE_SCHEMA} 를 품는다 — 그대로 내보내지 않는다
     * @param rewrittenSql         SL 치환이 <b>하나라도</b> 일어났을 때만 채운다
     * @param maskingAliasTrace    Masking 판정이 읽는 되짚기 — 함수·CASE 를 거친 자리가 빠진
     *                             {@code selectAliasTrace}. 둘을 바꿔 쓰면 한쪽은 라벨을 잃고 한쪽은 샌다
     * @param selectConcatenations 결과 헤더(소문자) → 이어 붙인 원본 컬럼들. 실행될 문장 기준
     * @param columnEqualities     실행될 문장이 같다고 건 컬럼 쌍
     * @param valueSources         결과 헤더(소문자) → 그 값이 나오는 원본 컬럼들(`테이블.컬럼` 또는 `컬럼`). 함수 인자·연산까지
     *                             따라간다 — API 응답에 싣는 마스킹 정책명 판정이 읽는다
     * @param codeValueTrace       결과 헤더(소문자) → 추론한 원본 컬럼. Code Mapping 역매핑만 {@code selectAliasTrace} 위에
     *                             덮어 읽는다 — searched CASE 의 추론이라 계보·Masking 이 읽으면 안 된다
     * @param lineageAliasTrace    적재 계보가 읽는 되짚기 — simple CASE 까지 빠진 {@code selectAliasTrace}
     * @param assemblyTrace        조립 문장으로 읽을 때의 역매핑 되짚기({@link SelectAliasTrace#extractAssembly})
     * @param setOperation         실행될 문장에 집합 연산이 있다 — 헤더는 첫 갈래가 정하는데 값은 모든 갈래에서 오므로
     *                             Code Mapping 역매핑이 라벨을 달지 않는다
     * @param changedHeaders       값이 함수·CASE·집계·윈도우를 거친 결과 헤더({@link SelectAliasTrace#extractChangedHeaders})
     */
    public record Analysis(boolean valid, List<String> errors, References references,
                           Map<String, Boolean> features, String rewrittenSql,
                           List<Applied> appliedRewrites, List<Site> comparisonSites,
                           Map<String, String> selectAliasTrace,
                           Map<String, String> maskingAliasTrace,
                           Map<String, String> selectSourceTables,
                           Map<String, Object> clauseBreakdown,
                           Map<String, List<SelectAliasTrace.SourceColumn>> selectConcatenations,
                           List<SelectAliasTrace.ColumnEquality> columnEqualities,
                           ExpressionRejection expressionRejection,
                           Map<String, List<String>> valueSources,
                           Map<String, String> codeValueTrace,
                           Map<String, String> lineageAliasTrace,
                           Map<String, SelectAliasTrace.SourceColumn> assemblyTrace,
                           boolean setOperation,
                           Set<String> changedHeaders) {

        public Analysis(boolean valid, List<String> errors, References references,
                        Map<String, Boolean> features, String rewrittenSql,
                        List<Applied> appliedRewrites, List<Site> comparisonSites,
                        Map<String, String> selectAliasTrace,
                        Map<String, String> maskingAliasTrace,
                        Map<String, String> selectSourceTables,
                        Map<String, Object> clauseBreakdown,
                        Map<String, List<SelectAliasTrace.SourceColumn>> selectConcatenations,
                        List<SelectAliasTrace.ColumnEquality> columnEqualities) {
            this(valid, errors, references, features, rewrittenSql, appliedRewrites, comparisonSites,
                    selectAliasTrace, maskingAliasTrace, selectSourceTables, clauseBreakdown,
                    selectConcatenations, columnEqualities, null, null, null, null, null, false, null);
        }

        /** {@code EXPRESSION('name')} 을 펴지 못했다 — 읽기는 됐지만 실행할 문장이 없다. */
        static Analysis expressionRejected(References references, Map<String, Boolean> features,
                                           ExpressionRejection rejection) {
            return new Analysis(true, List.of(), references, features, null,
                    List.of(), null, null, null, null, null, null, null, rejection, null, null, null, null, false,
                    null);
        }

        static Analysis invalid(String error) {
            return new Analysis(false, List.of(error), null, Map.of(), null,
                    List.of(), null, null, null, null, null, null, null);
        }
    }

    public static Analysis analyze(String sql, String dialectToken, Map<String, Object> manifest,
                                   boolean rewrite) {
        return analyze(sql, dialectToken, manifest, rewrite, null);
    }

    /** @param sourceId 소스 판정이 정한 문장의 소스 — SL 치환이 그 소스의 semantic table 만 읽는다. null 이면 모든 소스 */
    public static Analysis analyze(String sql, String dialectToken, Map<String, Object> manifest,
                                   boolean rewrite, Long sourceId) {
        Dialect dialect;
        try {
            dialect = Dialect.of(dialectToken);
        } catch (IllegalArgumentException e) {
            return Analysis.invalid(e.getMessage());
        }

        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            // 못 읽는 SQL 은 기대되는 결과라 WARN 이 아니다 — invalid 를 받은 호출자가 문맥과 함께 남긴다.
            // 메시지는 멈춘 자리의 토큰(조건 값일 수 있다)을 되풀이하므로 종류와 길이만 남긴다.
            log.debug("analyze 파싱 실패: {} (sqlLength={})", e.getClass().getSimpleName(),
                    sql == null ? 0 : sql.length());
            return Analysis.invalid(e.getMessage());
        }

        References references = SqlReferences.extract(parsed, dialect, manifest);
        Map<String, Boolean> features = features(parsed);

        // 1) SL 치환. manifest 가 없어도 태운다 — 그때 EXPRESSION() 은 부를 expression 이 없어 거부되고, 이름 치환은 없다.
        // EXPRESSION() 이 든 원문은 어느 DB 에서도 그 뜻으로 돌지 않는다 — 펴지 못하면 원문으로 진행하지 않는다.
        String executable = sql;
        Expression executableTree = parsed;
        List<Applied> appliedRewrites = List.of();
        if (rewrite) {
            try {
                SemanticRewrite.Result result = SemanticRewrite.apply(sql, parsed, dialect, manifest, sourceId);
                if (result.rejection() != null) {
                    return Analysis.expressionRejected(references, features, result.rejection());
                }
                if (result.changed()) {
                    Expression reparsed = SemanticRewrite.reparse(result.sql(), dialect);
                    if (reparsed != null) {
                        executable = result.sql();
                        executableTree = reparsed;
                        appliedRewrites = result.applied();
                    } else if (!ExpressionCalls.find(parsed).isEmpty()) {
                        return Analysis.expressionRejected(references, features, new ExpressionRejection(
                                ExpressionRejection.EXPANSION_FAILED,
                                "EXPRESSION() 을 편 SQL 을 읽지 못했습니다 — 그 expr 을 직접 써 넣습니다."));
                    }
                }
            } catch (RuntimeException e) {
                if (!ExpressionCalls.find(parsed).isEmpty()) {
                    log.warn("analyze EXPRESSION() 전개 실패", e);
                    return Analysis.expressionRejected(references, features, new ExpressionRejection(
                            ExpressionRejection.EXPANSION_FAILED,
                            "EXPRESSION() 을 펴지 못했습니다 — 그 expr 을 직접 써 넣습니다."));
                }
                log.warn("analyze SL 치환 실패 — 원문으로 진행한다", e);
            }
        }
        boolean slRewritten = !appliedRewrites.isEmpty();

        // 2) 비교 자리는 <b>실행될 문장</b>에서 뽑는다.
        List<Site> comparisonSites = null;
        try {
            comparisonSites = ComparisonSites.extract(executableTree, dialect);
        } catch (RuntimeException e) {
            log.warn("analyze 비교 자리 추출 실패 — 비교 자리 없이 진행한다", e);
            comparisonSites = null;
        }

        // 3) 별칭 되짚기 — 실행될 문장의 별칭이 결과 헤더가 된다.
        Map<String, String> selectAliasTrace = null;
        Map<String, String> maskingAliasTrace = null;
        Map<String, String> selectSourceTables = null;
        Map<String, List<SelectAliasTrace.SourceColumn>> selectConcatenations = null;
        List<SelectAliasTrace.ColumnEquality> columnEqualities = null;
        Map<String, List<String>> valueSources = null;
        Map<String, String> codeValueTrace = null;
        Map<String, String> lineageAliasTrace = null;
        Map<String, SelectAliasTrace.SourceColumn> assemblyTrace = null;
        Set<String> changedHeaders = null;
        try {
            selectAliasTrace = SelectAliasTrace.extract(executableTree);
            maskingAliasTrace = SelectAliasTrace.extractForMasking(executableTree);
            selectSourceTables = SelectAliasTrace.extractTables(executableTree);
            SelectAliasTrace.ColumnOwner owner = columnOwner(manifest);
            selectConcatenations = SelectAliasTrace.extractConcatenations(executableTree, owner);
            columnEqualities = SelectAliasTrace.extractColumnEqualities(executableTree, owner);
            valueSources = SelectAliasTrace.extractValueSources(executableTree);
            codeValueTrace = SelectAliasTrace.extractCodeValueTrace(executableTree);
            lineageAliasTrace = SelectAliasTrace.extractLineage(executableTree);
            assemblyTrace = SelectAliasTrace.extractAssembly(executableTree);
            changedHeaders = SelectAliasTrace.extractChangedHeaders(executableTree);
        } catch (RuntimeException e) {
            log.warn("analyze 별칭 되짚기 실패 — 결과 없이 진행한다", e);
        }

        // 4) 절 분해 — 표시용이라 <b>원문</b> 기준이다(비-치명적).
        Map<String, Object> clauseBreakdown = null;
        try {
            clauseBreakdown = ClauseBreakdown.extractWithSourceSchema(sql, parsed, dialect, features);
        } catch (RuntimeException e) {
            log.warn("analyze 절 분해 실패 — 결과 없이 진행한다", e);
        }

        return new Analysis(true, List.of(), references, features,
                slRewritten ? executable : null,
                appliedRewrites, comparisonSites, selectAliasTrace, maskingAliasTrace, selectSourceTables,
                clauseBreakdown, selectConcatenations, columnEqualities, null, valueSources, codeValueTrace,
                lineageAliasTrace, assemblyTrace, AstNodes.hasSetOperation(executable), changedHeaders);
    }

    /**
     * 한정자 없는 컬럼의 소속 — 후보 실테이블 중 SL 에 그 컬럼을 가진 semantic table 이 하나뿐일 때 그 테이블.
     * 실행될 문장은 SL 치환 뒤라 테이블이 물리 이름이므로 semantic table 의 물리 테이블명과 맞춘다.
     */
    static SelectAliasTrace.ColumnOwner columnOwner(Map<String, Object> manifest) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return SelectAliasTrace.ColumnOwner.NONE;
        }
        return (column, candidates) -> {
            String found = null;
            for (String candidate : candidates) {
                if (candidate != null && tableHasColumn(semanticTables, candidate, column)) {
                    if (found != null) {
                        return null;
                    }
                    found = candidate;
                }
            }
            return found;
        };
    }

    private static boolean tableHasColumn(List<?> semanticTables, String table, String column) {
        for (Object entry : semanticTables) {
            if (!(entry instanceof Map<?, ?> semanticTable)
                    || !(semanticTable.get("node_relation") instanceof Map<?, ?> relation)
                    || !table.equalsIgnoreCase(String.valueOf(relation.get("alias")))
                    || !(semanticTable.get("columns") instanceof List<?> semanticColumns)) {
                continue;
            }
            for (Object columnEntry : semanticColumns) {
                if (columnEntry instanceof Map<?, ?> semanticColumn
                        && column.equalsIgnoreCase(String.valueOf(semanticColumn.get("column")))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 표시·분해가 "부분임" 을 판단하는 재료. */
    static Map<String, Boolean> features(Expression parsed) {
        Map<String, Boolean> features = new LinkedHashMap<>();
        // EXISTS (…)·MULTISET (…) 는 안쪽 SELECT 를 Subquery 로 감싸지 않고 바로 단다 — Subquery 만 세면
        // 같은 조건을 `IN (SELECT …)` 로 쓸 때만 partial 이 선다.
        features.put("has_subquery", !parsed.findAll(Subquery.class).isEmpty()
                || !parsed.findAll(Exists.class).isEmpty()
                || !parsed.findAll(Multiset.class).isEmpty());
        features.put("has_window_function", !parsed.findAll(Window.class).isEmpty());
        features.put("has_cte", !parsed.findAll(With.class).isEmpty());
        features.put("has_union", !parsed.findAll(SetOperation.class).isEmpty());
        return features;
    }

    /** 응답 wire 모양 — 소비자가 읽는 키 이름은 계약이다. */
    public static Map<String, Object> toWire(Analysis analysis) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        Map<String, Object> parse = new LinkedHashMap<>();
        parse.put("valid", analysis.valid());
        parse.put("errors", analysis.errors());
        out.put("parse", parse);
        if (!analysis.valid()) {
            return out;
        }

        Map<String, Object> references = new LinkedHashMap<>();
        List<Map<String, Object>> columns = new ArrayList<>();
        for (SqlReferences.ColumnRef column : analysis.references().columns()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("table", column.table());
            entry.put("column", column.column());
            if (column.freeQualifier() != null) {
                entry.put("free_qualifier", column.freeQualifier());
            }
            columns.add(entry);
        }
        references.put("columns", columns);
        references.put("tables", analysis.references().tables());
        references.put("bare_names", analysis.references().bareNames());
        out.put("references", references);

        out.put("features", analysis.features());
        out.put("rewritten_sql", analysis.rewrittenSql());

        List<Map<String, Object>> applied = new ArrayList<>();
        for (Applied rule : analysis.appliedRewrites()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("kind", rule.kind());
            entry.put("from", rule.from());
            entry.put("to", rule.to());
            if (rule.target() != null) {
                entry.put("target", rule.target());
            }
            applied.add(entry);
        }
        out.put("applied_rewrites", applied);

        out.put("comparison_sites", analysis.comparisonSites() == null ? null
                : analysis.comparisonSites().stream().map(SqlAnalyzer::siteToWire).toList());
        out.put("select_alias_trace", analysis.selectAliasTrace());
        out.put("select_source_tables", analysis.selectSourceTables());
        out.put("clause_breakdown", analysis.clauseBreakdown());
        return out;
    }

    private static Map<String, Object> siteToWire(Site site) {
        Map<String, Object> column = new LinkedHashMap<>();
        column.put("table", site.column().table());
        column.put("column", site.column().column());
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("site_id", site.siteId());
        entry.put("column", column);
        entry.put("op", site.op());
        entry.put("literals", site.literals());
        return entry;
    }
}

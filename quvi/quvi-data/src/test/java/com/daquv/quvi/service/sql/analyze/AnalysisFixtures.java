package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.CompileSqlResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 분석·컴파일 결과를 파서를 돌리지 않고 세운다 — 특정 참조·특징 모양만 필요한 단위 테스트용.
 *
 * <p>여기를 거치지 않고 각 테스트가 결과를 직접 조립하면, 손으로 쓴 모양이 분석기가 실제로 내는
 * 것과 어긋나도 아무도 모른다. 한 자리에 모아 두면 그 어긋남이 이 파일 하나의 컴파일 에러가 된다.
 */
public final class AnalysisFixtures {

    private AnalysisFixtures() {
    }

    public static Analyzed analyzed() {
        return new Analyzed();
    }

    /** 읽히지 않는 SQL — 참조는 null 이다("없다" 가 아니라 "모른다"). */
    public static AnalyzeSqlResult unreadable(String error) {
        return new AnalyzeSqlResult(new SqlAnalyzer.Analysis(
                false, List.of(error), null, Map.of(), null, List.of(), null, null, null, null, null, null, null));
    }

    public static SqlReferences.ColumnRef col(String table, String column) {
        return new SqlReferences.ColumnRef(table, column, null);
    }

    public static SqlReferences.ColumnRef freeCol(String freeQualifier, String column) {
        return new SqlReferences.ColumnRef(null, column, freeQualifier);
    }

    public static ComparisonSites.Site site(int siteId, String table, String column,
                                            String op, String... literals) {
        return new ComparisonSites.Site(siteId, new ComparisonSites.ColumnRef(table, column),
                op, List.of(literals));
    }

    public static CompileSqlResult compiled(int statementCount, Boolean readOnly,
                                            String statementType, String... outputColumns) {
        return new CompileSqlResult(new SqlCompiler.Compilation(
                true, List.of(), statementCount, readOnly, statementType,
                outputColumns.length == 0 ? null : List.of(outputColumns)));
    }

    public static CompileSqlResult uncompilable(String error) {
        return new CompileSqlResult(new SqlCompiler.Compilation(
                false, List.of(error), null, null, null, null));
    }

    public static final class Analyzed {

        private final List<SqlReferences.ColumnRef> columns = new ArrayList<>();
        private final List<String> tables = new ArrayList<>();
        private final Map<String, Boolean> features = new LinkedHashMap<>();
        private final List<SemanticRewrite.Applied> appliedRewrites = new ArrayList<>();
        private String rewrittenSql;
        private List<ComparisonSites.Site> comparisonSites;
        private Map<String, String> selectAliasTrace;
        private Map<String, Object> clauseBreakdown;

        public Analyzed tables(String... names) {
            this.tables.addAll(List.of(names));
            return this;
        }

        public Analyzed columns(SqlReferences.ColumnRef... refs) {
            this.columns.addAll(List.of(refs));
            return this;
        }

        public Analyzed feature(String name, boolean present) {
            this.features.put(name, present);
            return this;
        }

        public Analyzed rewrittenSql(String sql) {
            this.rewrittenSql = sql;
            return this;
        }

        public Analyzed appliedRewrite(String kind, String from, String to, String target) {
            this.appliedRewrites.add(new SemanticRewrite.Applied(kind, from, to, target));
            return this;
        }

        public Analyzed comparisonSites(ComparisonSites.Site... sites) {
            this.comparisonSites = List.of(sites);
            return this;
        }

        public Analyzed selectAliasTrace(Map<String, String> trace) {
            this.selectAliasTrace = trace;
            return this;
        }

        public Analyzed clauseBreakdown(Map<String, Object> breakdown) {
            this.clauseBreakdown = breakdown;
            return this;
        }

        public AnalyzeSqlResult build() {
            return new AnalyzeSqlResult(new SqlAnalyzer.Analysis(
                    true, List.of(),
                    new SqlReferences.References(columns, tables, List.of(), List.of()),
                    Map.copyOf(features), rewrittenSql, List.copyOf(appliedRewrites),
                    comparisonSites, selectAliasTrace, selectAliasTrace, null, clauseBreakdown, null, null));
        }
    }
}

package com.daquv.quvi.service.sql.analyze;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.Token;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import lombok.extern.slf4j.Slf4j;

/**
 * SQL 한 건을 읽는 진입점 — 분석({@link SqlAnalyzer})과 문법·읽기전용 판정({@link SqlCompiler}).
 *
 * <p>방언과 SL manifest 를 <b>인스턴스에 묶어</b> 둔다: 호출자는 대개 한 요청 안에서 같은 방언·같은
 * manifest 로 여러 번 부르고, manifest 는 DB 에서 조립하는 것이라 매번 만들면 같은 요청에서 두 번
 * 시리얼라이즈된다.
 *
 * <p><b>부르는 스레드에서 그대로 돈다</b>(CPU 계산 하나). 병렬이 필요하면 호출자가
 * {@code Async.supplyAsync} 로 감싼다 — 여기서 감싸면 즉시 결과를 쓰는 대다수 호출자가 스레드
 * 전환을 이유 없이 떠안는다.
 *
 * <p>결과는 {@link SqlAnalyzer} 가 낸 타입 그대로다. {@code clause_breakdown} 하나만 {@link JsonNode}
 * 인데, 그것은 <b>실제로 nl2sql 응답에 실려 나가는</b> 미동결 스키마라서다 — 나머지를 JSON 으로
 * 되말면 컴파일러가 키 오타를 못 잡는다(틀린 키는 예외가 아니라 조용한 null 이 된다).
 */
@Slf4j
public class SqlAnalysisService {

    private final SemanticLayerLoader semanticLayerLoader;
    private final String dialect;

    /**
     * @param semanticLayerLoader {@code null} 이면 SL 치환 없이 원문만 읽는다 — 카탈로그 검증
     *                            경로와 compile 전용 호출자가 그 형태로 쓴다
     * @param dialect             null/blank 금지
     */
    public SqlAnalysisService(SemanticLayerLoader semanticLayerLoader, String dialect) {
        if (dialect == null || dialect.isBlank()) {
            throw new IllegalArgumentException("dialect가 필요합니다.");
        }
        this.semanticLayerLoader = semanticLayerLoader;
        this.dialect = dialect;
    }

    /**
     * 이 분석기가 읽는 loader — 같은 문장의 셰이퍼가 이어 받아 manifest 를 한 번만 읽게 한다. {@code null} 이면
     * manifest 없이 만든 분석기다.
     */
    public SemanticLayerLoader semanticLayerLoader() {
        return semanticLayerLoader;
    }

    /** 같은 manifest 를 다른 방언으로 읽는 분석기 — loader 를 함께 써 manifest 를 다시 읽지 않는다. */
    public SqlAnalysisService inDialect(String other) {
        return dialect.equals(other) ? this : new SqlAnalysisService(semanticLayerLoader, other);
    }

    public AnalyzeSqlResult analyze(String sql, boolean rewrite) {
        return analyze(sql, rewrite, null);
    }

    /** @param sourceId 소스 판정이 정한 문장의 소스 — SL 치환이 그 소스의 semantic table 만 읽는다. null 이면 모든 소스 */
    public AnalyzeSqlResult analyze(String sql, boolean rewrite, Long sourceId) {
        Map<String, Object> manifest = semanticLayerLoader != null
                ? semanticLayerLoader.loadSemanticLayer() : null;
        return new AnalyzeSqlResult(SqlAnalyzer.analyze(sql, dialect, manifest, rewrite, sourceId));
    }

    /**
     * {@code analyze(sql, false)} 의 references 를 sql 과 함께 정하는 나머지 입력(방언, manifest 중 참조 추출이 읽는 것).
     * 두 분석기의 이 값이 같으면 같은 sql 의 references 도 같다. manifest 를 읽지 못하면 그 예외가 난다.
     */
    public ReferencesInputs referencesInputs() {
        Map<String, Object> manifest = semanticLayerLoader != null
                ? semanticLayerLoader.loadSemanticLayer() : null;
        return new ReferencesInputs(dialect, SqlReferences.manifestQualifiers(manifest));
    }

    /** @param manifestQualifiers null 이면 manifest 없이 읽는 분석기다 — 빈 집합과 다르다 */
    public record ReferencesInputs(String dialect, Set<String> manifestQualifiers) {
        public ReferencesInputs {
            manifestQualifiers = manifestQualifiers == null ? null : Set.copyOf(manifestQualifiers);
        }
    }

    /**
     * {@code EXPRESSION('name')} 만 편 문장. 호출이 없으면 원문 그대로다.
     *
     * @return 펴지 못하면 rejection 이 차 있고 sql 은 원문이다
     */
    public SemanticRewrite.Result expandExpressionCalls(String sql) {
        Dialect parsedAs = Dialect.of(dialect);
        Expression parsed = SqlAst.parseOne(sql, parsedAs);
        if (ExpressionCalls.find(parsed).isEmpty()) {
            return new SemanticRewrite.Result(sql, List.of());
        }
        Map<String, Object> manifest = semanticLayerLoader != null ? semanticLayerLoader.loadSemanticLayer() : null;
        return SemanticRewrite.expandOnly(sql, parsed, parsedAs, manifest);
    }

    /**
     * 쓰기 문장의 이름 해소 — semantic table·semantic column 이름을 물리 이름으로, 물리 테이블 이름은 database·schema 로 한정한다.
     * Semantic Layer 에 없는 이름(새로 만드는 테이블·컬럼)은 적힌 그대로다. {@link #analyze} 는 조회만 읽어 쓰기를 읽지 못한다.
     * 읽지 못한 문장·한 토막에 문장이 여럿인 토막은 적힌 그대로 둔다.
     *
     * @return {@code rejection} 이 차 있으면 sql 은 원문이고 실행하면 안 된다
     */
    public SemanticRewrite.Result resolveWriteNames(String sql) {
        Map<String, Object> manifest = semanticLayerLoader != null ? semanticLayerLoader.loadSemanticLayer() : null;
        Dialect parsedAs = Dialect.of(dialect);
        StringBuilder out = new StringBuilder();
        List<SemanticRewrite.Applied> applied = new ArrayList<>();
        int copied = 0;
        for (List<Token> segment : SqlCompiler.statements(sql, parsedAs)) {
            int start = segment.get(0).start();
            int end = segment.get(segment.size() - 1).end();
            String text = sql.substring(start, end);
            List<Expression> roots;
            try {
                roots = SqlAst.parseStatements(text, parsedAs);
            } catch (RuntimeException e) {
                roots = List.of();
            }
            String resolved = text;
            if (roots.size() == 1) {
                // 계산식은 쓸 자리가 없다 — 펴서 돌리지 않고 거절한다.
                if (!ExpressionCalls.find(roots.get(0)).isEmpty()) {
                    return new SemanticRewrite.Result(sql, List.of(), new ExpressionRejection(
                            ExpressionRejection.MISPLACED, "a statement that is not read-only may not call "
                                    + "EXPRESSION()"));
                }
                SemanticRewrite.Result result = SemanticRewrite.apply(text, roots.get(0), parsedAs, manifest);
                if (result.rejection() != null) {
                    return new SemanticRewrite.Result(sql, List.of(), result.rejection());
                }
                resolved = result.sql();
                applied.addAll(result.applied());
            }
            out.append(sql, copied, start).append(resolved);
            copied = end;
        }
        return new SemanticRewrite.Result(out.append(sql, copied, sql.length()).toString(), applied);
    }

    public CompileSqlResult compile(String sql) {
        return new CompileSqlResult(SqlCompiler.compile(sql, dialect));
    }

    public static final class AnalyzeSqlResult {

        private final SqlAnalyzer.Analysis analysis;
        // withNames 로 갈아 끼운 참조·분해 — named 가 false 면 analysis 의 것을 그대로 읽는다.
        private final boolean named;
        private final SqlReferences.References namedReferences;
        private final JsonNode namedClauseBreakdown;

        public AnalyzeSqlResult(SqlAnalyzer.Analysis analysis) {
            this(analysis, false, null, null);
        }

        private AnalyzeSqlResult(SqlAnalyzer.Analysis analysis, boolean named,
                                 SqlReferences.References namedReferences, JsonNode namedClauseBreakdown) {
            this.analysis = analysis;
            this.named = named;
            this.namedReferences = namedReferences;
            this.namedClauseBreakdown = namedClauseBreakdown;
        }

        /** 참조와 절별 분해만 바꾼 같은 분석 — 나머지(비교 자리·되짚기·거부 까닭)는 그대로다. */
        public AnalyzeSqlResult withNames(SqlReferences.References references, JsonNode clauseBreakdown) {
            return new AnalyzeSqlResult(analysis, true, references, clauseBreakdown);
        }

        /** 읽히지 않는 SQL 이면 false — 그때 나머지는 비어 있고 {@link #getReferences()} 는 null 이다. */
        public boolean isValid() {
            return analysis != null && analysis.valid();
        }

        public List<String> getErrors() {
            return analysis == null || analysis.errors() == null
                    ? Collections.emptyList() : analysis.errors();
        }

        public String getRewrittenSql() {
            return analysis == null ? null : analysis.rewrittenSql();
        }

        /** null 이 아니면 {@code EXPRESSION('name')} 을 펴지 못한 것이다 — 그 문장은 실행하지 않는다. */
        public ExpressionRejection getExpressionRejection() {
            return analysis == null ? null : analysis.expressionRejection();
        }

        /** {@code !isValid()} 면 null — "참조가 없다" 가 아니라 "읽지 못했다" 이므로 빈 값과 섞지 않는다. */
        public SqlReferences.References getReferences() {
            if (named) {
                return namedReferences;
            }
            return analysis == null ? null : analysis.references();
        }

        public Map<String, Boolean> getFeatures() {
            return analysis == null || analysis.features() == null
                    ? Collections.emptyMap() : analysis.features();
        }

        /**
         * 최외곽 SELECT 절별 분해(표시 전용 파생, pre-rewrite AST 기준 — semantic column 이름 보존).
         *
         * <p>이 하나만 {@link JsonNode} 인 이유: 스키마를 동결하지 않은 채 nl2sql 응답으로 그대로
         * 나간다({@code queryBreakdown}). 없으면 null.
         */
        public JsonNode getClauseBreakdown() {
            // 호출마다 새 트리다 — 소비자가 제자리에서 라벨·값을 덧붙인다.
            if (named) {
                return namedClauseBreakdown == null ? null : namedClauseBreakdown.deepCopy();
            }
            JsonNode breakdown = getClauseBreakdownWithSourceSchema();
            if (breakdown != null) {
                breakdown.findParents(ClauseBreakdown.SOURCE_SCHEMA)
                        .forEach(entry -> ((ObjectNode) entry).remove(ClauseBreakdown.SOURCE_SCHEMA));
            }
            return breakdown;
        }

        /**
         * 이름을 접기 전의 절별 분해 — 소속 테이블에 붙여 쓴 schema({@link ClauseBreakdown#SOURCE_SCHEMA})를 품는다.
         * 이름을 접는 쪽만 읽는다. 호출마다 새 트리다.
         */
        public JsonNode getClauseBreakdownWithSourceSchema() {
            Map<String, Object> breakdown = analysis == null ? null : analysis.clauseBreakdown();
            return breakdown == null ? null : JsonMappers.DEFAULT.valueToTree(breakdown);
        }

        /**
         * SL rewrite 가 <b>실제로 치환한 자리</b> — 등록된 카탈로그가 아니라 이번 호출에 SQL 로 들어간 것만
         * (이미 물리 이름인 no-op 은 빠진다). {@code rewrite=false} 로 부른 호출이면 빈 리스트.
         *
         * <p>이 rewrite 는 전부 식별자 치환이라 {@code from} 이 입력 SQL 에 그대로 남는다 — 그래서
         * 실행문을 따로 보관하지 않아도 원문 + 이 목록으로 되돌려진다.
         */
        public List<AppliedRewrite> getAppliedRewrites() {
            if (analysis == null || analysis.appliedRewrites() == null) {
                return Collections.emptyList();
            }
            List<AppliedRewrite> out = new ArrayList<>(analysis.appliedRewrites().size());
            for (SemanticRewrite.Applied a : analysis.appliedRewrites()) {
                out.add(new AppliedRewrite(a.kind(), a.from(), a.to(), a.target()));
            }
            return out;
        }

        // alias 키는 lowercase 정규화 (DB의 case-insensitive row key 매칭 대응). 집계/window/CASE 결과는 제외.
        public Map<String, String> getSelectAliasTrace() {
            return analysis == null || analysis.selectAliasTrace() == null
                    ? Collections.emptyMap() : analysis.selectAliasTrace();
        }

        // Masking 판정용 되짚기 — 함수·CASE 를 거친 자리가 빠진다. SensitiveMasker 에 넘기는 것은 늘 이것이다.
        public Map<String, String> getMaskingAliasTrace() {
            return analysis == null || analysis.maskingAliasTrace() == null
                    ? Collections.emptyMap() : analysis.maskingAliasTrace();
        }

        // 적재 계보용 되짚기 — simple CASE 까지 빠진다. 추출이 적재 컬럼의 계보로 남기는 것은 늘 이것이다.
        public Map<String, String> getLineageAliasTrace() {
            return analysis == null || analysis.lineageAliasTrace() == null
                    ? Collections.emptyMap() : analysis.lineageAliasTrace();
        }

        // 조립 문장의 역매핑용 되짚기 — 집계·윈도우·CASE 로 값이 바뀐 헤더는 컬럼이 빈 문자열이다.
        public Map<String, SelectAliasTrace.SourceColumn> getAssemblyTrace() {
            return analysis == null || analysis.assemblyTrace() == null
                    ? Collections.emptyMap() : analysis.assemblyTrace();
        }

        // alias(lowercase) → 원본 컬럼이 속한 실테이블. 소속을 단정한 자리만 실린다.
        public Map<String, String> getSelectSourceTables() {
            return analysis == null || analysis.selectSourceTables() == null
                    ? Collections.emptyMap() : analysis.selectSourceTables();
        }

        // alias(lowercase) → 그 값이 나오는 원본 컬럼들(`테이블.컬럼` 또는 `컬럼`). 함수 인자·연산까지 따라간다.
        // API 응답에 싣는 마스킹 정책명 판정이 읽는다.
        public Map<String, List<String>> getValueSources() {
            return analysis == null || analysis.valueSources() == null
                    ? Collections.emptyMap() : analysis.valueSources();
        }

        // alias(lowercase) → 이어 붙인 원본 컬럼들(순서대로). 컬럼 둘 이상을 이어 붙인 자리만 실린다.
        public Map<String, List<SelectAliasTrace.SourceColumn>> getSelectConcatenations() {
            return analysis == null || analysis.selectConcatenations() == null
                    ? Collections.emptyMap() : analysis.selectConcatenations();
        }

        // 값이 함수·CASE·집계·윈도우를 거친 alias(lowercase) — 적재되면 조합 코드의 조각이 되지 못한다.
        public Set<String> getChangedHeaders() {
            return analysis == null || analysis.changedHeaders() == null
                    ? Collections.emptySet() : analysis.changedHeaders();
        }

        public List<SelectAliasTrace.ColumnEquality> getColumnEqualities() {
            return analysis == null || analysis.columnEqualities() == null
                    ? Collections.emptyList() : analysis.columnEqualities();
        }

        // alias(lowercase) → searched CASE 에서 추론한 원본 컬럼. Code Mapping 역매핑만 읽는다.
        public Map<String, String> getCodeValueTrace() {
            return analysis == null || analysis.codeValueTrace() == null
                    ? Collections.emptyMap() : analysis.codeValueTrace();
        }

        // 실행될 문장에 집합 연산이 있는가. 읽지 못한 문장이면 false.
        public boolean isSetOperation() {
            return analysis != null && analysis.setOperation();
        }

        // rewrite=false 또는 manifest 없음이면 empty.
        public List<ComparisonSite> getComparisonSites() {
            if (analysis == null || analysis.comparisonSites() == null) {
                return Collections.emptyList();
            }
            List<ComparisonSite> out = new ArrayList<>(analysis.comparisonSites().size());
            for (ComparisonSites.Site site : analysis.comparisonSites()) {
                ComparisonSites.ColumnRef col = site.column();
                if (col == null || col.column() == null) continue;
                out.add(new ComparisonSite(site.siteId(), col.table(), col.column(),
                        site.op(), site.literals(), site.escape()));
            }
            return out;
        }
    }

    /**
     * SL rewrite 가 치환한 한 자리. {@code kind} = "TABLE"(semantic table→물리 테이블) | "COLUMN"(semantic column→물리 컬럼)
     * | "EXPRESSION"({@code EXPRESSION('name')} 호출→전개한 Expression 본문).
     *
     * <p>{@code target} 은 COLUMN 에서 <b>실제로 매칭된 semantic table 이름</b>이다. qualifier 가 semantic table 이름이 아니면
     * 전 semantic table 을 훑어 첫 매치를 쓰므로(best-effort), 같은 컬럼명이 여러 semantic table 에 있을 때
     * 오매칭을 드러내는 유일한 단서다.
     */
    public record AppliedRewrite(String kind, String from, String to, String target) {
    }

    /**
     * 컬럼과 문자열 리터럴이 맞붙은 비교 자리 하나 — 조건 값 Masking 이 읽는다.
     *
     * <p>{@code columnTable} 은 <b>SQL 의 별칭이 아니라 실제 소스 이름</b>이다 — 분석기가 scope
     * 해석으로 환원해 실어준다. <b>null 은 "소속 미해석"</b>: CTE·파생테이블 참조, 다중 소스에서의
     * 무수식 컬럼, scope 밖 참조처럼 소속을 단정할 수 없는 자리다. "main DB 소속"이라는
     * 뜻이 아니므로 null 을 main 으로 읽으면 안 된다.
     *
     * <p>{@code escape} 는 {@code LIKE}·{@code ILIKE} 의 {@code ESCAPE} 문자다. 없으면 null.
     */
    public record ComparisonSite(int siteId, String columnTable, String columnName,
                                 String op, List<String> literals, String escape) {
        public ComparisonSite {
            literals = literals == null ? List.of() : List.copyOf(literals);
        }

        public ComparisonSite(int siteId, String columnTable, String columnName,
                              String op, List<String> literals) {
            this(siteId, columnTable, columnName, op, literals, null);
        }
    }

    public static final class CompileSqlResult {

        private final SqlCompiler.Compilation compilation;

        public CompileSqlResult(SqlCompiler.Compilation compilation) {
            this.compilation = compilation;
        }

        public boolean isValid() {
            return compilation != null && compilation.valid();
        }

        public Integer getStatementCount() {
            return compilation == null ? null : compilation.statementCount();
        }

        public Boolean isReadOnly() {
            return compilation == null ? null : compilation.readOnly();
        }

        public String getStatementType() {
            return compilation == null ? null : compilation.statementType();
        }

        /** 쓰기로 읽은 까닭이 SX-C3 의 몇째 줄인가 — 0 은 줄을 가리지 않았다. */
        public int getRow() {
            return compilation == null ? 0 : compilation.row();
        }

        /**
         * 최외곽 SELECT 출력 컬럼 이름(순서대로). 신뢰 가능하게 열거 못하면(SELECT * / 미명명 식 /
         * 비-Query) null. NO_EXECUTION columnMetadata 미리보기에만 사용.
         */
        public List<String> getOutputColumns() {
            return compilation == null ? null : compilation.outputColumns();
        }

        public String getErrorMessage() {
            if (compilation == null || compilation.errors() == null || compilation.errors().isEmpty()) {
                return null;
            }
            return compilation.errors().get(0);
        }
    }
}

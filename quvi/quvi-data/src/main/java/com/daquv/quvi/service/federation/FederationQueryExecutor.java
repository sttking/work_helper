package com.daquv.quvi.service.federation;

import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutionClearance;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.OutsideSemanticSchemaException;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.FederationRead;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Table;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * federation 실행 코어 — <b>agentState 비의존</b> 공유 실행기.
 *
 * <p>맡는 것은 셋뿐이다: 추출 하나를 그 source 에 실행해 substrate 로 적재하고(extract), 적재된
 * 것들에 대한 조립 문장을 substrate 에서 돌린다(assemble). <b>문장을 분해하지도 재작성하지도
 * 않는다</b> — 무엇을 얼마나 끌어올지는 저자의 몫이고, 한도를 넘으면 좁히라는 신호로 돌려준다.
 *
 * <p>⛔ <b>이 오케스트레이션을 여기 밖에서 다시 조립하지 말 것.</b> chat 과 report 가 같은 SQL 을
 * 각자 실행하면 report 가 단일-source {@code SqlExecutor.execute} 로 재실행해, 첨부 표를 고객 DB 에서
 * 찾지 못하고 0행이 된다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FederationQueryExecutor {

    public static final String MAIN_SOURCE = "main";
    /** JDBC main-source streaming 적재 batch 행 수(= fetch 힌트). */
    private static final int SLICE_FETCH_BATCH = 1000;
    /** 보고서 실행이 sink 에 넘기는 batch 행 수(= fetch 힌트). */
    public static final int REPORT_STREAM_BATCH = 1000;

    private final SqlExecutor sqlExecutor;
    private final FederationSubstrate federationSubstrate;
    private final SqlServiceFactory sqlServiceFactory;
    private final SemanticService semanticService;
    private final SemanticSqlGateway semanticSqlGateway;
    // 리포트 결과 라벨링(역방향 Code Mapping).
    private final ReverseCodeMappingApplier reverseCodeMappingApplier;
    private final LoadLineageRegistry loadLineage;
    // Query Guard 는 quvi.query-guard.enabled=false 면 bean 미등록이라 ObjectProvider 로 null-safe.
    private final ObjectProvider<QueryGuardGateService> queryGuardGateProvider;
    // 소스가 갈린 문장의 실행은 Federation SQL 모듈이 진다 — 그 모듈이 이 실행기를 쓰므로 생성 순환을 피해 늦게 받는다.
    private final ObjectProvider<FederationSqlPath> federationSqlPath;

    /**
     * 추출 하나 — agent 가 쓴 SELECT 와, 시스템이 유도한 실행 좌표.
     *
     * @param loadName  적재될 이름. semantic table 이름에서 유도된 값이고 물리명이 아니다
     * @param semanticTableName 계보의 근거가 될 semantic table 이름. semantic table 을 안 짚은 추출이면 {@code null}
     * @param maskingAliasTrace 추출 문장의 Masking 되짚기. {@code null} 이면 이 적재 위의 조립을 Masking 이 판정하지 않는다
     * @param valueSources 추출 결과 헤더(소문자) → 그 값이 나오는 원본 컬럼들. 조립 결과의 정책명 판정이 적재 컬럼을 물리 컬럼으로
     *                     되짚는 데 쓴다. {@code null} 이면 이 적재의 컬럼은 이름으로만 판정된다
     * @param semanticTableByTable {@link LoadLineageRegistry#semanticTableByTable} 의 값. semantic table 을 여럿 짚은 추출이 계보의 소속을
     *                     컬럼마다 정하게 한다. {@code null} 이면 모든 컬럼이 {@code semanticTableName} 소속이다
     */
    public record Extraction(ExecutableSql sql, String loadName, String semanticTableName,
                             Map<String, String> maskingAliasTrace, Map<String, List<String>> valueSources,
                             Map<String, String> semanticTableByTable) {

        public Extraction(ExecutableSql sql, String loadName, String semanticTableName) {
            this(sql, loadName, semanticTableName, null, null, null);
        }

        public Extraction(ExecutableSql sql, String loadName, String semanticTableName,
                          Map<String, String> maskingAliasTrace) {
            this(sql, loadName, semanticTableName, maskingAliasTrace, null, null);
        }

        public Extraction(ExecutableSql sql, String loadName, String semanticTableName,
                          Map<String, String> maskingAliasTrace, Map<String, List<String>> valueSources) {
            this(sql, loadName, semanticTableName, maskingAliasTrace, valueSources, null);
        }
    }

    /**
     * 추출의 결과 — 적재명·스키마·행 수, 그리고 <b>적재됐는가</b>.
     *
     * <p>{@code rowCount} 는 소스가 낸 정확한 전체 행 수다(하한이 아니다). 한도를 넘거나 substrate 가
     * 받지 못하면 {@code loaded=false} 로 돌아오고 적재는 남지 않는다 — 조회 결과는 그것과 무관하게 반환된다.
     * 행 자체는 여기 싣지 않는다; 조회 표현은 별도 sink 가 만든다.
     */
    public record LoadedSlice(String loadName, List<ColumnHeader> columns, long rowCount,
                              boolean loaded, String refusalReason) {

        static LoadedSlice loaded(String loadName, List<ColumnHeader> columns, long rowCount) {
            return new LoadedSlice(loadName, columns, rowCount, true, null);
        }

        static LoadedSlice refused(String loadName, List<ColumnHeader> columns, long rowCount,
                                   String reason) {
            return new LoadedSlice(loadName, columns, rowCount, false, reason);
        }
    }

    /**
     * 조립 문장의 정적 판정 — 참조 이름과 되짚기. 되짚기는 적재 컬럼 어휘다 — 물리 컬럼으로는
     * {@link LoadLineageRegistry#toPhysical} 이 옮긴다.
     *
     * @param selectAliasTrace   역매핑이 읽는 되짚기 — 집계·윈도우·CASE 로 값이 바뀐 헤더는 빈 문자열이다(적재 계보도 이름도 찾지 않는다)
     * @param maskingAliasTrace  Masking 판정이 읽는 되짚기 — 함수·CASE 를 거친 자리가 빠진다
     * @param selectSourceTables 결과 헤더(소문자) → 그 컬럼의 적재표
     * @param clauseBreakdown    조립 문장의 절별 분해 — 적재 컬럼 어휘다. 분해하지 못했으면 null
     */
    public record AssemblyPlan(Set<String> references, Map<String, String> selectAliasTrace,
                               Map<String, String> maskingAliasTrace,
                               Map<String, String> selectSourceTables,
                               SelectAliasTrace.Concatenations concatenations,
                               List<SqlAnalysisService.ComparisonSite> comparisonSites,
                               Map<String, List<String>> valueSources,
                               JsonNode clauseBreakdown) {

        public AssemblyPlan {
            comparisonSites = comparisonSites == null ? List.of() : comparisonSites;
            valueSources = valueSources == null ? Map.of() : valueSources;
        }

        public AssemblyPlan(Set<String> references, Map<String, String> selectAliasTrace,
                            Map<String, String> maskingAliasTrace, Map<String, String> selectSourceTables,
                            SelectAliasTrace.Concatenations concatenations,
                            List<SqlAnalysisService.ComparisonSite> comparisonSites) {
            this(references, selectAliasTrace, maskingAliasTrace, selectSourceTables, concatenations, comparisonSites,
                    Map.of(), null);
        }

        public AssemblyPlan(Set<String> references, Map<String, String> selectAliasTrace) {
            this(references, selectAliasTrace, Map.of(), Map.of(), SelectAliasTrace.Concatenations.NONE, List.of());
        }
    }

    /** federation 오케스트레이션의 정직한 거부/실패 — 호출자가 kind 별로 응답 포맷을 정한다. */
    public static class FederationException extends RuntimeException {
        public enum Kind { EXTRACTION_FAILED, ASSEMBLY_FAILED, GATE_BLOCKED, SCOPE_LIMIT }

        // DuckDB 오류의 머리말 — "Conversion Error: …". 원문 안의 값이 머리말로 읽히지 않게 첫 것만 본다.
        private static final Pattern SUBSTRATE_ERROR = Pattern.compile("([A-Za-z][A-Za-z ]*?) Error: ");
        private static final Set<String> STATEMENT_ONLY_ERRORS = Set.of("Parser", "Binder", "Catalog");

        private final Kind kind;
        private final transient QueryGuardGateService.QueryGuardGateDecision gateDecision;

        public FederationException(Kind kind, String message) {
            super(message);
            this.kind = kind;
            this.gateDecision = null;
        }

        /** 게이트가 막은 추출 — 판정을 함께 실어 호출자가 근거와 가장 가까운 안전한 형태를 돌려줄 수 있게 한다. */
        public FederationException(QueryGuardGateService.QueryGuardGateDecision blocked) {
            super(blocked.getErrorMessageText());
            this.kind = Kind.GATE_BLOCKED;
            this.gateDecision = blocked;
        }

        /** {@code cause} 는 DB 가 낸 원 예외다 — 열 권한 번역이 래퍼가 아니라 그 문구를 읽는다. */
        public FederationException(Kind kind, String message, Throwable cause) {
            super(message, cause);
            this.kind = kind;
            this.gateDecision = null;
        }

        public Kind getKind() {
            return kind;
        }

        /**
         * 조립 오류의 원문에 적재한 값이 실릴 수 있으면 그 오류의 종류("Conversion Error"), 아니면 {@code null}. 적재한 행은 원본이라
         * Masking 이 걸린 컬럼을 읽은 조립이면 호출자는 원문 대신 이것만 낸다.
         */
        public String assemblyErrorWithValues() {
            if (kind != Kind.ASSEMBLY_FAILED) {
                return null;
            }
            // SQLState 가 없어 오류 머리말로 가른다 — 문법·이름 오류는 문장만 되풀이하고, 머리말이 없는 것은 quvi-data 가 쓴
            // 문구(실행 시간 상한)다.
            String type = assemblyErrorType();
            return type != null && !STATEMENT_ONLY_ERRORS.contains(type) ? type + " Error" : null;
        }

        /** 조립 오류의 머리말이 말하는 종류("Conversion"·"Binder"), 머리말이 없거나 조립 오류가 아니면 {@code null}. */
        public String assemblyErrorType() {
            if (kind != Kind.ASSEMBLY_FAILED || getMessage() == null) {
                return null;
            }
            Matcher error = SUBSTRATE_ERROR.matcher(getMessage());
            return error.find() ? error.group(1) : null;
        }

        /** {@link Kind#GATE_BLOCKED} 일 때만 있다. */
        public QueryGuardGateService.QueryGuardGateDecision getGateDecision() {
            return gateDecision;
        }
    }

    // ── ② 추출·적재 ──────────────────────────────────────────────────────────

    /**
     * 추출 하나를 실행해 substrate 에 적재한다. 반환값이 곧 적재 결과(이름·스키마·행 수)다 — 별도 왕복이 없다.
     *
     * <p>{@code lineageAliasTrace} 는 적재 컬럼의 계보가 된다. 없으면 계보 없이 적재한다 —
     * Code Mapping 이 그 컬럼에서 홉을 못 타는 것이 정확한 서술이다.
     *
     * <p>{@code viewSink} 가 있으면 <b>같은 한 번의 읽기</b>가 조회 갈래로도 흐른다 — 적재 sink 는
     * 한도까지만 받고 조회 sink 는 끝까지 받는다. 한도 초과는 예외가 아니라 {@code loaded=false} 인
     * 반환값이다(적재는 drop, 조회는 성립). federation source 세 갈래(JDBC main · BigQuery main · 첨부)가 모두 tee 를
     * 세운다 — PROXY 는 transport 가 {@link DbTransport.Operation#TYPED_FETCH} 불가라고 답해 그 이유로 거부된다.
     *
     * @throws FederationException 게이트 차단 · 추출 실행 실패
     */
    public LoadedSlice extractAndLoad(String workflowId, String userId, DbSource dbConnection,
            Extraction extraction, Map<String, String> lineageAliasTrace,
            SqlExecutor.RowBatchHandler viewSink) {
        return extractAndLoad(workflowId, userId, dbConnection, extraction, lineageAliasTrace,
                Map.of(), SelectAliasTrace.Concatenations.NONE, viewSink);
    }

    /**
     * @param selectSourceTables 추출 문장의 결과 헤더 → 실테이블. 계보가 컬럼의 소속까지 기록한다
     * @param concatenations     추출 문장이 이어 붙인 컬럼과 같다고 건 컬럼 쌍 — 조립 결과의 조합 코드 역매핑 재료
     */
    public LoadedSlice extractAndLoad(String workflowId, String userId, DbSource dbConnection,
            Extraction extraction, Map<String, String> lineageAliasTrace,
            Map<String, String> selectSourceTables, SelectAliasTrace.Concatenations concatenations,
            SqlExecutor.RowBatchHandler viewSink) {

        // federation 에서 빼는 판정은 transport 의 답 한 곳이다 — 여기서 transport 를 골라 막으면 그 답이 모르는
        // 두 번째 관문이 된다. Query Guard 관문보다 먼저 묻는다: 못 읽을 문장을 판정·실측에 남기지 않는다.
        DbTransport.Support typedFetch = dbConnection.transport().support(DbTransport.Operation.TYPED_FETCH);
        if (!typedFetch.available()) {
            throw new FederationException(FederationException.Kind.EXTRACTION_FAILED,
                    "이 DB Source 는 federation 의 source 로 쓸 수 없습니다 — " + typedFetch.reason());
        }
        ExecutableSql sql = extraction.sql();
        LoadedSlice loaded;
        try {
            // transport 마다 갈 곳이 하나다 — default 를 두지 않아 transport 가 늘면 여기가 컴파일로 짚힌다.
            loaded = switch (dbConnection.transport()) {
                case JDBC -> streamCheckMaterialize(dbConnection, workflowId, userId, extraction, sql, viewSink);
                case BIGQUERY -> streamCheckMaterializeBigQuery(dbConnection, workflowId, userId, extraction,
                        sql, viewSink);
                case SALESFORCE -> streamCheckMaterializeSalesforce(dbConnection, workflowId, userId, extraction,
                        sql, viewSink);
                // 위 TYPED_FETCH 판정이 PROXY 를 먼저 거부한다. 전량을 힙에 들고 "N행 이상" 으로 거부하는 buffered 경로는 없다.
                case PROXY -> throw new IllegalStateException(
                        "PROXY 는 TYPED_FETCH 불가라 위에서 거부됩니다 — 여기 올 수 없습니다.");
            };
        } catch (FederationScopeLimitException e) {
            // substrate 를 아예 못 열었다 — 걷을 적재도 없고, 좁혀 쓰라는 신호도 틀렸다.
            throw new FederationException(FederationException.Kind.SCOPE_LIMIT, e.getMessage());
        } catch (RuntimeException e) {
            // 실패한 적재를 남기지 않는다 — 그대로 두면 거부해 놓고 잘린 표를 조립이 짚는다(조용한 절단).
            federationSubstrate.dropLoad(workflowId, extraction.loadName());
            throw e;
        }
        if (!loaded.loaded()) {
            // 한도 초과 — 적재만 거부한다. 조회 결과는 viewSink 가 이미 받아 뒀다. 여기서 drop 하지
            // 않으면 "적재 안 됨"이라 말해 놓고 한도만큼 잘린 표가 남아 조립이 그것을 짚는다.
            federationSubstrate.dropLoad(workflowId, extraction.loadName());
            log.info("[federation] 적재 거부(조회는 성립) - workflowId={}, load={}, rows={}",
                    workflowId, extraction.loadName(), loaded.rowCount());
            return loaded;
        }
        // 집합연산 추출은 헤더가 첫 갈래의 것이고 값은 모든 갈래에서 온다 — 추출 결과의 판정처럼 전부 되짚지 못한 것으로 둔다.
        boolean setOperation = AstNodes.hasSetOperation(sql.sql());
        if (setOperation) {
            loadLineage.recordWithoutSource(workflowId, extraction.loadName(), extraction.semanticTableName(),
                    loaded.columns());
        } else {
            loadLineage.recordExtraction(workflowId, extraction.loadName(), extraction.semanticTableName(),
                    extraction.semanticTableByTable(), lineageAliasTrace, selectSourceTables, concatenations);
        }
        if (extraction.maskingAliasTrace() != null) {
            loadLineage.recordMasking(workflowId, extraction.loadName(), sql.sql(),
                    setOperation ? Map.of() : extraction.maskingAliasTrace(),
                    loaded.columns());
        }
        if (extraction.valueSources() != null) {
            loadLineage.recordValueSources(workflowId, extraction.loadName(), extraction.valueSources());
        }
        log.info("[federation] 적재 완료 - workflowId={}, load={}, rows={}, cols={}",
                workflowId, loaded.loadName(), loaded.rowCount(), loaded.columns().size());
        return loaded;
    }

    /**
     * 적재된 이름 중 이번 추출이 쓸 수 있는 이름을 고른다 — 같은 semantic table 을 조건 달리해 두 번 추출하면
     * 순번이 붙는다.
     */
    public String deriveLoadName(String workflowId, String semanticTableName, Set<String> reservedNames) {
        return LoadName.derive(semanticTableName, federationSubstrate.loadedNames(workflowId), reservedNames);
    }

    // ── ④ 조립 ───────────────────────────────────────────────────────────────

    /** 조립 문장의 읽기 전용·단일 문장 판정 — substrate(DuckDB) 방언으로 읽는다. 본 연결의 방언으로 읽으면 DuckDB 문장이 깨진다. */
    public SqlReadOnlyGuard.Verdict checkAssemblyReadOnly(String userId, String sql) {
        return SqlReadOnlyGuard.check(sqlServiceFactory.createSqlAnalysis(null, userId, "duckdb", semanticService), sql);
    }

    /**
     * 조립 문장의 참조 이름과 alias trace — substrate dialect(DuckDB)로 파싱한다.
     *
     * <p>main dialect 로 파싱하지 않는 이유: 이 문장은 DuckDB 문법으로 쓰였고 시스템은 dialect
     * 변환을 하지 않는다. 파싱 실패는 빈 판정으로 흡수한다 — 빈 참조는 "보관한 이름을 읽지 않는다" 가
     * 아니므로, 그 문장을 소스로 보내려는 호출자는 보관한 이름을 읽는지 따로 확인해야 한다.
     */
    public AssemblyPlan analyzeAssembly(String userId, String sql) {
        try {
            SqlAnalysisService client = sqlServiceFactory.createSqlAnalysis(
                    null, userId, "duckdb", semanticService);
            AnalyzeSqlResult result = client.analyze(sql, false);
            if (result == null) {
                return new AssemblyPlan(Set.of(), Map.of());
            }
            Map<String, String> codeTrace = new LinkedHashMap<>();
            Map<String, String> sourceTables = new LinkedHashMap<>(result.getSelectSourceTables());
            result.getAssemblyTrace().forEach((header, source) -> {
                codeTrace.put(header, source.column());
                if (source.table() != null) {
                    // searched CASE 에서 추론한 컬럼의 적재표는 별칭 되짚기에 없다.
                    sourceTables.putIfAbsent(header, source.table());
                }
            });
            return new AssemblyPlan(withoutTableFunctions(tableRefsFrom(result), sql), codeTrace,
                    result.getMaskingAliasTrace(), sourceTables,
                    new SelectAliasTrace.Concatenations(result.getSelectConcatenations(), result.getColumnEqualities(),
                            Map.of(), result.isSetOperation()),
                    result.getComparisonSites(), result.getValueSources(), result.getClauseBreakdown());
        } catch (Exception e) {
            log.info("[federation] 조립 판정 analyze 실패 — 참조 없음으로 돌려준다: {}", e.getMessage());
            return new AssemblyPlan(Set.of(), Map.of());
        }
    }

    /**
     * 적재된 것들에 대한 조립 문장 실행. 시스템은 재작성하지 않는다 — DuckDB 가 검증하고
     * 에러는 그대로 agent self-correction 의 입력이 된다.
     */
    public SqlResult assemble(String workflowId, String assemblySql) {
        try {
            return federationSubstrate.query(workflowId, assemblySql);
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : "DuckDB 조립 실행 실패";
            throw new FederationException(FederationException.Kind.ASSEMBLY_FAILED, msg);
        }
    }

    /**
     * 조립 문장을 <b>streaming</b> 으로 실행 — 결과를 batch 단위로 {@code sink} 에 흘린다.
     * 반환값은 정확한 전체 행 수.
     *
     * <p>{@link #assemble} 과 같은 문장·같은 검증이고 결과를 힙에 담지 않는 것만 다르다. 추출의
     * 조회 갈래가 durable store 로 흘러가는 것과 같은 seam 을 조립도 탄다 — 같은 100만 행이 단일
     * 소스로 나오면 store 로 가고 조립으로 나오면 힙에 얹히는 비대칭이 여기서 닫힌다.
     */
    public long assembleStreaming(String workflowId, String assemblySql,
            SqlExecutor.RowBatchHandler sink) {
        try {
            return federationSubstrate.queryStreaming(workflowId, assemblySql, sink);
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : "DuckDB 조립 실행 실패";
            throw new FederationException(FederationException.Kind.ASSEMBLY_FAILED, msg);
        }
    }

    // ── report(report) 진입점 ─────────────────────────────────────────

    /**
     * report(report) 용 단일 SQL 실행 — 권한 셰이핑과 라벨링을 거쳐 고객 DB 에서 돌고, 행을 힙에 모으지 않고 batch 로
     * {@code sink} 에 흘린다. 보고서 실행 경로는 결과를 자르지 않으므로 행 수가 얼마든 끝까지 흘린다.
     *
     * <p>결과 컬럼이 main DB 코드 컬럼일 수 있어 흘리기 전에 라벨링을 거친다 — 같은 데이터를 chat 에서 보면 라벨, 리포트에서
     * 보면 코드인 비대칭을 막는다. 이번 실행에 셰이핑이 실제로 걸렸는가({@link ShapedStream#accessApplied()})는 남이 올린
     * 보고서를 여는 사람 권한으로 다시 돌리는 자리가 고지 문구를 세우는 데 쓴다 — 범위에 규칙이 있다는 사실과 답이 갈릴 수
     * 있다(규칙이 있어도 이번 문장이 그 semantic table 을 안 건드리면 셰이핑은 안 걸린다).
     *
     * <p>계약: {@code sink} 가 받는 batch 는 이미 라벨링(역방향 Code Mapping)을 지난 것이다. 라벨이 덮인
     * 컬럼의 VARCHAR 정정은 흐름이 끝나야 알 수 있어 {@code onHeader} 가 아니라 반환값의
     * {@link ShapedStream#columns()} 에 실린다 — sink 는 끝난 뒤 그 헤더로 바꿔 들어야 한다.
     */
    public ShapedStream executeShapedStreaming(String rawSql, DbSource dbConnection,
            String workflowId, String userId, int batchSize, SqlExecutor.RowBatchHandler sink) {
        return executeShapedStreaming(rawSql, dbConnection, null, workflowId, userId, batchSize, sink);
    }

    /**
     * @param universeId 저장물의 Universe — {@code dbConnection} 을 묶은 Universe 여야 한다. 문장은 그 Universe 의 main 으로
     *                   푼다. null 이면 {@link #versionOf(DbSource, String)} 로 푼다
     */
    public ShapedStream executeShapedStreaming(String rawSql, DbSource dbConnection, Long universeId,
            String workflowId, String userId, int batchSize, SqlExecutor.RowBatchHandler sink) {
        if (rawSql == null || rawSql.isBlank() || dbConnection == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "실행할 SQL 과 연결이 필요합니다.");
        }
        // version 은 나누기 판정보다 먼저, 한 번만 푼다 — 소스가 갈린 문장과 한 소스 문장이 같은 저장물의 좌표를 써야 한다.
        // 실행하는 사람이 지금 고른 Universe 로 나누면 같은 이름의 semantic table 을 둔 다른 Universe 의 소스에서 돈다.
        // 저장물의 Universe 를 아는 자리는 그것으로 푼다 — 대리 갱신은 소유자로 도는데, 소유자가 같은 DB Source 를 묶은 다른
        // Universe 로 옮겨 갔으면 실행하는 사람으로 푼 Version 은 그쪽 Semantic Layer 다.
        Long versionId = universeId != null ? semanticSqlGateway.mainVersionIdOf(universeId)
                : versionOf(dbConnection, userId);
        // 나누기를 먼저 본다 — 조각마다 방언이 달라 문장 전체를 한 방언으로 읽는 관문이 이미 막힐 수 있다. 한 소스로
        // 끝나는 문장은 비어서 돌아오므로 아래 경로는 그대로다.
        FederationSqlPath path = federationSqlPath == null ? null : federationSqlPath.getIfAvailable();
        FederationSqlPath.Attempt federationSql = path == null ? FederationSqlPath.Attempt.NOT_FEDERATION_SQL
                : path.stream(rawSql, versionId, workflowId, userId, sink);
        if (federationSql.ran() != null) {
            return federationSql.ran();
        }
        Shaped shaped = shape(rawSql, dbConnection, workflowId, userId, versionId, federationSql.splitProblem());
        SemanticSqlGateway.Rewritten rewritten = shaped.rewritten();
        SemanticSqlGateway.Executable executable = shaped.executable();
        Relabeling relabeling = new Relabeling(sink, dbConnection, userId, shaped.versionId(), rewritten);
        // 고객 DB 로 나가는 자리라 Query Guard 를 지난다 — 보고서 dataset·watermark·Data Endpoint·알림 조건·이벤트 확인이 다
        // 여기로 온다. 이것은 추출 조각이 아니라 한 문장 실행이라 nl2sql·agent SQL·편집기와 같은 막는 단계로 판정한다(YJ-Q005).
        // 소스가 갈린 문장의 조각은 위 경로가 추출 단계(YJ-Q036)로 판정한다.
        boolean sourceCut;
        try {
            sourceCut = gateSingleRun(dbConnection, workflowId, userId, executable.sql(),
                    clearance -> sqlExecutor.executeStreaming(executable.sql(), dbConnection, workflowId, userId,
                            batchSize, relabeling, clearance));
        } catch (RuntimeException e) {
            // 열 권한이 걸린 문장의 "그런 컬럼 없음" 은 실행 실패가 아니라 shape() 의 거부와 같은 등급이다 — 목록을 filler 가 채우는
            // 배포에서는 이것이 유일한 신호라, 실행 실패로 흘리면 Data Endpoint 를 부른 밖의 agent 가 같은 위반을 배포마다 달리 받는다.
            RuntimeException denied = AccessDenialGrade.refusalFromDbError(executable, rewritten.names(), e);
            if (denied == null && touchesMasked(rewritten)) {
                denied = AccessDenialGrade.withoutMaskedValues(e);
            }
            throw denied != null ? denied : e;
        }
        List<ColumnHeader> columns = relabeling.columns();
        // 행은 원본으로 흘린다 — 이 결과는 스냅샷으로 저장돼 agent 의 문서 수정에도 다시 쓰인다. 사람에게
        // 나갈 때 가릴 판정만 실행한 자리에서 굳힌다: 저장된 스냅샷을 읽는 자리에는 문장도 라인리지도 없다.
        AccessShaper shaper = rewritten.target() == null ? null : rewritten.target().accessShaper();
        return new ShapedStream(columns, executable.accessApplied(), executable.distortionContexts(),
                maskPlan(shaper == null ? null : shaper.operatorCatalog(), rewritten, columns),
                maskPlan(shaper == null ? null : shaper.userCatalog(), rewritten, columns),
                executable.accessRules(), executable.rewrites(), sourceCut,
                rewritten.firstPass() == null ? null : rewritten.firstPass().getClauseBreakdown());
    }

    /** 관문을 지난 문장 — 실행문과 그것을 만든 해석, 그리고 문장을 푼 Semantic Layer version. */
    public record Shaped(SemanticSqlGateway.Rewritten rewritten, SemanticSqlGateway.Executable executable,
            Long versionId) {
    }

    /**
     * 저장된 문장을 실행할 Semantic Layer version — 그 문장의 DB Source 로 Universe 를 정한다. 실행하는 사람의 Universe 는
     * 그 DB Source 를 묶을 때만 쓰인다. 정하지 못하면 다른 Universe 로 내려가지 않고 던진다.
     */
    public Long versionOf(DbSource dbConnection, String userId) {
        return semanticSqlGateway.resolveVersionId(SemanticSqlRequest.builder()
                .userId(userId).connection(dbConnection).build());
    }

    /**
     * 보고서 실행이 문장 하나에 거는 관문. 소스가 갈린 문장은 조각 하나하나가 이것을 지난다.
     *
     * @param versionId {@link #versionOf} 로 저장된 문장 전체에 대해 푼 것 — 조각의 DB Source 로 다시 풀면 조각마다 다른
     *                  Universe 로 갈 수 있다
     * @throws RefusedBeforeExecutionException 거부 — 사유가 그대로 호출자에게 간다
     */
    public Shaped shape(String rawSql, DbSource dbConnection, String workflowId, String userId, Long versionId) {
        return shape(rawSql, dbConnection, workflowId, userId, versionId, null);
    }

    // 나누는 쪽이 까닭을 내지 못했다 — 소스마다 묶은 CTE·서브쿼리가 없어 나눠 볼 것조차 없었다(FED-I13.1 2행). 저장된 문장은
    // "그룹마다 따로 묻고 합치라" 는 대화용 조언을 따를 수 없으므로, 나뉘는 모양을 말한다.
    private static String unsplitShape(SqlSourceRouter.Route route) {
        String semanticTables = route.semanticTableNames() == null || route.semanticTableNames().isEmpty() ? ""
                : " (" + String.join(", ", route.semanticTableNames()) + ")";
        return "소스가 다른 table" + semanticTables + " 을 소스별 CTE 나 서브쿼리 안이 아닌 곳에서 바로 읽습니다."
                + " 소스마다 그 소스의 table 만 읽는 CTE 하나로 묶고, 바깥 문장은 그 이름들만 읽으세요.";
    }

    private Shaped shape(String rawSql, DbSource dbConnection, String workflowId, String userId, Long versionId,
            String splitProblem) {
        // 리포트가 들고 있는 SQL 은 후처리 전 본문이다 — 여기가 그 SQL 이 실행되는 유일한 지점이라
        // 넷이 전부 여기서 한 번 걸린다. 저작 시점의 해석을 재사용하지 않는 이유: 그 사이에 권한
        // 규칙도 Code Mapping 도 이름도 바뀌고, 재사용하면 그 변화가 통째로 누락된다.
        // version 은 호출자가 한 번 푼 것을 받는다 — 이름 해소와 라벨링이 같은 version 을 봐야 한다.
        SemanticSqlRequest request = SemanticSqlRequest.builder()
                .sql(rawSql)
                .userId(userId)
                .attributes(RequestAttributeContext.current())
                .connection(dbConnection)
                .versionId(versionId)
                .option(SqlExecutionOption.EXECUTE)
                .logCtx("report:" + workflowId)
                .build();
        SemanticSqlGateway.Rewritten rewritten = semanticSqlGateway.rewrite(request);
        if (rewritten.rejected()) {
            // 나눌 수 없다는 사실은 소스가 갈려 거부될 때에만 까닭으로 붙는다.
            boolean crossSource = rewritten.route() != null && rewritten.route().rejected();
            throw new RefusedBeforeExecutionException(ExceptionMessage.INVALID_INPUT, rewritten.rejectReason()
                    + (crossSource ? " — 나눌 수 없습니다: "
                            + (splitProblem != null ? splitProblem : unsplitShape(rewritten.route())) : ""));
        }
        SemanticSqlGateway.Executable executable = semanticSqlGateway.toExecutable(rewritten, request);
        // 거부는 예외로 올린다: 호출자(리포트 갱신·generate)가 이미 실패를 빈 결과로 흡수하고
        // 있어, 미필터 행을 돌려주는 대신 데이터 없음으로 떨어진다.
        if (executable.semanticSchemaRefusal() != null) {
            // 이름을 고치면 풀리는 거부다 — 권한 오류로 접으면 숨긴 열·오타가 "권한 없음" 으로 읽혀 아무도 이름을 고치지 않는다.
            throw new OutsideSemanticSchemaException(executable.semanticSchemaRefusal());
        }
        if (executable.accessRejected()) {
            // 권한 셰이핑의 거부는 등급을 싣고 간다 — 다른 거부와 같은 권한 오류로 접으면 Data Endpoint 를 부른 밖의 agent 가
            // table 거부를 "돌지 못했다" 로 받는다. 질의 agent·콘솔 agent·SQL 편집기와 같은 등급이다.
            throw new AccessRefusalException(AccessDenialGrade.of(executable),
                    executable.accessRejectReason() != null ? executable.accessRejectReason()
                            : "Access Rule 때문에 이 데이터를 조회할 수 없습니다.");
        }
        if (executable.compileError() != null) {
            throw new RefusedBeforeExecutionException(ExceptionMessage.INVALID_INPUT, executable.compileError());
        }
        return new Shaped(rewritten, executable, versionId);
    }

    /**
     * 관문을 지난 문장이 일반 사용자에게 가리는 컬럼을 짚었나 — 짚었으면 DB 오류 원문에 그 원본 값이 실릴 수 있다. 실행한 사람과 답을
     * 받는 사람이 다를 수 있어(대리 갱신, Data Endpoint 를 부른 앱) 가장 센 쪽으로 본다.
     */
    public static boolean touchesMasked(SemanticSqlGateway.Rewritten rewritten) {
        AccessShaper shaper = rewritten.target() == null ? null : rewritten.target().accessShaper();
        return shaper != null && SensitiveMasker.touchesSensitive(shaper.userCatalog(), rewritten.sql(),
                rewritten.maskingAliasTrace());
    }

    private static Map<Integer, MaskFormat> maskPlan(SensitiveMasker.Catalog catalog,
            SemanticSqlGateway.Rewritten rewritten, List<ColumnHeader> columns) {
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(
                catalog, rewritten.sql(), rewritten.maskingAliasTrace());
        return masker == null ? Map.of() : masker.columnPlan(columns);
    }

    /**
     * streaming 실행 1회의 행 밖의 것 — 끝난 뒤의 헤더와, 그 행이 Access Rule 안에서 계산됐는지·가릴 판정.
     * 필드의 뜻은 {@link ShapedExecution} 과 같다.
     *
     * @param columns 라벨이 덮인 컬럼이 VARCHAR 로 정정된 헤더. 결과 없이 비운 실행이면 빈 목록이다
     * @param accessRules 이번 실행에 실제로 들어간 규칙 — 물리 이름·식을 품으므로 밖에 낼 때는
     *                    {@code AccessDisclosure} 를 거친다
     * @param rewrites 문장이 실행되기까지 겪은 변환 전부 — 형식 치환·이름 해석·값 해석·Access Rule 주입(SX-C4). 나눠 돈 문장은
     *                 조각의 것을 이어 붙인 목록이다. 이 실행을 되짚어 보여 주는 자리가 읽는다
     * @param sourceCut 소스(PROXY gateway)가 앞 행만 돌려주고 뒤에 더 있다고 밝혔다 — sink 가 받은 행은 전체가 아니다.
     *                  행 수나 그것으로 계산한 값을 쓰는 호출자는 거부하거나 "더 있음" 으로 넘긴다
     * @param queryBreakdown 실행한 문장의 절별 분해({@code deep} 포함, 라벨·상수식 평가·Code Mapping 명칭을 얹지 않은 것).
     *                  분해하지 못했으면 null. 나눠 돈 문장은 조합 문장의 것이라 {@code partial} 이 선다
     */
    public record ShapedStream(List<ColumnHeader> columns, boolean accessApplied,
            Set<String> distortionContexts, Map<Integer, MaskFormat> operatorMask,
            Map<Integer, MaskFormat> userMask, List<AccessShaper.AppliedRule> accessRules,
            List<ExecutionRewrite> rewrites, boolean sourceCut, JsonNode queryBreakdown) {

        public ShapedStream {
            accessRules = accessRules == null ? List.of() : List.copyOf(accessRules);
            rewrites = rewrites == null ? List.of() : List.copyOf(rewrites);
        }

        public ShapedStream(List<ColumnHeader> columns, boolean accessApplied,
                Set<String> distortionContexts, Map<Integer, MaskFormat> operatorMask,
                Map<Integer, MaskFormat> userMask, List<AccessShaper.AppliedRule> accessRules,
                List<ExecutionRewrite> rewrites, boolean sourceCut) {
            this(columns, accessApplied, distortionContexts, operatorMask, userMask, accessRules, rewrites, sourceCut,
                    null);
        }

        public ShapedStream(List<ColumnHeader> columns, boolean accessApplied,
                Set<String> distortionContexts, Map<Integer, MaskFormat> operatorMask,
                Map<Integer, MaskFormat> userMask, List<AccessShaper.AppliedRule> accessRules,
                List<ExecutionRewrite> rewrites) {
            this(columns, accessApplied, distortionContexts, operatorMask, userMask, accessRules, rewrites, false);
        }

        public ShapedStream(List<ColumnHeader> columns, boolean accessApplied,
                Set<String> distortionContexts, Map<Integer, MaskFormat> operatorMask,
                Map<Integer, MaskFormat> userMask, List<AccessShaper.AppliedRule> accessRules) {
            this(columns, accessApplied, distortionContexts, operatorMask, userMask, accessRules, List.of(), false);
        }
    }

    /**
     * 실행 1회의 행과, 그 행이 Access Rule 안에서 계산됐는지.
     *
     * @param operatorMask 이 행을 운영자에게 낼 때 가릴 컬럼(위치 → 형식). <b>행 자체는 원본이다</b>
     * @param userMask     일반 사용자에게 낼 때의 것 — {@code operatorMask} 를 포함한다
     */
    public record ShapedExecution(SqlResult rows, boolean accessApplied,
            Set<String> distortionContexts, Map<Integer, MaskFormat> operatorMask,
            Map<Integer, MaskFormat> userMask) {
        /** 가릴 것이 없는 실행. */
        public ShapedExecution(SqlResult rows, boolean accessApplied, Set<String> distortionContexts) {
            this(rows, accessApplied, distortionContexts, Map.of(), Map.of());
        }
    }

    /**
     * 리포트 결과의 라벨링(역방향 Code Mapping) — 코드값 셀을 사용자 라벨로 덮으며 {@code sink} 로 넘긴다.
     *
     * <p>version 은 문장을 풀 때({@link #shape}) 정해진 것을 그대로 받는다 — 리포트 진입점엔 chat 의
     * agentState 같은 version 캐리어가 없어, 여기서 따로 풀면 이름 해소와 다른 version 이 될 수 있다.
     * mapper 는 첫 행이 왔을 때 만든다 — 0행 결과는 Code Mapping 을 읽지 않는다.
     */
    private final class Relabeling implements SqlExecutor.RowBatchHandler {
        private final SqlExecutor.RowBatchHandler sink;
        private final DbSource dbConnection;
        private final String userId;
        private final Long versionId;
        private final SemanticSqlGateway.Rewritten rewritten;
        private boolean enabled;
        private boolean mapperResolved;
        private ReverseCodeMappingApplier.BatchMapper mapper;
        private List<ColumnHeader> header = List.of();

        Relabeling(SqlExecutor.RowBatchHandler sink, DbSource dbConnection, String userId, Long versionId,
                SemanticSqlGateway.Rewritten rewritten) {
            this.sink = sink;
            this.dbConnection = dbConnection;
            this.userId = userId;
            this.versionId = versionId;
            this.rewritten = rewritten;
            this.enabled = dbConnection != null && dbConnection.getId() != null;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) throws Exception {
            header = columns != null ? columns : List.of();
            sink.onHeader(header);
        }

        @Override
        public void onBatch(List<Object[]> batch) throws Exception {
            if (enabled && batch != null && !batch.isEmpty()) {
                if (!mapperResolved) {
                    // 되짚기는 관문이 문장을 풀며 이미 낸 것이라 분석을 더 부르지 않는다. 빼면 별칭·조합 컬럼이 소스가 갈린
                    // 보고서에서만 라벨을 단다.
                    // 계보 홉을 걸지 않는다 — 한 소스로 끝나는 문장이라 결과 컬럼은 물리 컬럼이다. 걸면 같은 Query Scope 에
                    // 적재된 같은 이름 컬럼의 출처 사전을 빌린다.
                    mapper = reverseCodeMappingApplier.newBatchMapper(userId, versionId, new ReverseCodeMappingApplier.Evidence(
                            rewritten.selectAliasTrace(), rewritten.concatenations(), null));
                    mapperResolved = true;
                }
                if (mapper != null) {
                    mapper.apply(header, batch);
                }
            }
            sink.onBatch(batch);
        }

        // 받는 쪽의 더 받지 않겠다는 뜻과 꼬리 행 요청을 원천에 그대로 전한다 — 막으면 BigQuery 는 남은 page 를 끝까지 읽는다.
        @Override
        public boolean wantsMore() {
            return sink.wantsMore();
        }

        @Override
        public int tailRows() {
            return sink.tailRows();
        }

        @Override
        public void onRestSkipped(long totalRows, List<Object[]> lastRows) throws Exception {
            // 건너뜀은 첫 batch 가 간 뒤에만 오므로 mapper 는 이미 정해져 있다. 꼬리 행도 본문 행과 같은 라벨을 달아 넘긴다.
            if (mapper != null && lastRows != null && !lastRows.isEmpty()) {
                mapper.apply(header, lastRows);
            }
            sink.onRestSkipped(totalRows, lastRows);
        }

        List<ColumnHeader> columns() {
            return mapper == null ? header
                    : ReverseCodeMappingApplier.retypeVarchar(header, mapper.mappedColumnIndices());
        }
    }

    // ── 추출 실행 헬퍼 (agentState 비의존) ────────────────────────────────────

    /**
     * 추출 문장 하나를 Query Guard 게이트에 통과시켜 실행한다.
     *
     * <p>판정 대상 DbSource 는 <b>이 추출이 갈 DbSource</b>이다. 조립(substrate DuckDB)과 첨부 추출은 고객 DB 로
     * 나가지 않으므로 이 자리에 오지 않는다 — 게이트 대상 판별을 따로 두지 않는 이유다.
     *
     * <p>실측은 타임아웃으로 끊긴 실패에서도 남긴다 — 그 사건이야말로 pool 이 배워야 할 것이라
     * 성공했을 때만 기록하면 게이트가 자기 오판을 영원히 모른다. 그 밖의 실패는 남기지 않는다.
     */
    private <T> T gateExtraction(DbSource dbConnection, String workflowId, String userId,
            ExecutableSql sql, String loadName, Function<ExecutionClearance, T> body) {
        QueryGuardGateService gate = queryGuardGateProvider.getIfAvailable();
        QueryGuardGateService.Stage stage =
                gate == null ? QueryGuardGateService.Stage.OFF : gate.federationGateMode().stage();
        return gated(gate, stage, dbConnection, workflowId, userId, sql, stage + " load=" + loadName, body);
    }

    /** 추출 조각이 아닌 한 문장 실행 — main 경로의 막는 단계로 판정한다. Query Guard 가 없는 배포면 판정하지 않는다. */
    private <T> T gateSingleRun(DbSource dbConnection, String workflowId, String userId,
            ExecutableSql sql, Function<ExecutionClearance, T> body) {
        return gated(queryGuardGateProvider.getIfAvailable(), QueryGuardGateService.Stage.BLOCK, dbConnection,
                workflowId, userId, sql, "single run", body);
    }

    private <T> T gated(QueryGuardGateService gate, QueryGuardGateService.Stage stage, DbSource dbConnection,
            String workflowId, String userId, ExecutableSql sql, String what, Function<ExecutionClearance, T> body) {
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(gate, sql, dbConnection, userId,
                workflowId, stage);
        if (admission.judgedBlock()) {
            log.info("[federation] Query Guard gate - workflowId={}, {}, reason={}",
                    workflowId, what, admission.decision().getErrorMessageText());
        }
        if (admission.blocked()) {
            throw new FederationException(admission.decision());
        }
        // 한도 초과로 우리가 끊은 추출(SqlExecutor.SliceOverflowException)은 시간 초과가 아닌 실패라 실측이 남지 않는다 —
        // 소요시간이 그 문장의 비용이 아니다.
        return admission.run(body);
    }

    /**
     * JDBC main-source 추출을 fetch-batch→INSERT-batch <b>streaming</b> 으로 적재하고, 같은 읽기를
     * 조회 갈래로도 흘린다(tee).
     *
     * <p>커서는 끝까지 간다 — 조회에는 한도가 없다. 적재 sink 만 한도에서 그만 받고, 넘었으면
     * {@code loaded=false} 로 돌아간다(호출자가 drop 한다). 행 수는 하한이 아니라 실수다.
     */
    private LoadedSlice streamCheckMaterialize(DbSource dbConnection, String workflowId,
            String userId, Extraction extraction, ExecutableSql sql, SqlExecutor.RowBatchHandler viewSink) {
        int max = federationSubstrate.getSliceMaxRows();
        return teeAndLoad(workflowId, extraction, max, viewSink, "추출 stream-적재 실패",
                sink -> gateExtraction(dbConnection, workflowId, userId, sql, extraction.loadName(),
                        clearance -> sqlExecutor.executeForFederationStreaming(sql, dbConnection,
                                workflowId, userId, SLICE_FETCH_BATCH, sink, clearance)));
    }

    /**
     * BigQuery main-source 추출을 <b>2단계 streaming</b> 으로 적재하고 조회 갈래로도 흘린다(tee).
     *
     * <p>JDBC 판과 다른 점 하나 — <b>넘칠 것이 확정이면 적재를 시작하지 않는다.</b> BigQuery 는 읽기
     * 전에 결과 행 수를 보고하므로, 한도를 넘는 것이 이미 확정된 추출에 적재 표를 만들고 한도만큼
     * INSERT 한 뒤 되지울 이유가 없다. 그때는 substrate Connection 도 열지 않는다(적재명 등록도 없다).
     * JDBC 커서는 이 판단을 못 해서 한도까지 넣었다가 되지운다 — 능력 차이지 정책 차이가 아니다.
     *
     * <p>조회 갈래에는 한도가 없다 — 적재를 처음부터 포기한 경우에도 조회 결과는 일반 조회와 같다.
     * 받는 쪽이 그만 받겠다고 하면(보관 창·표본이 참) 남은 page 는 받지 않고 BigQuery 가 센 행 수와
     * 마지막 행만 받는다. 적재가 진행 중이면 행 수를 실제로 세야 하므로 끝까지 읽는다 — BigQuery 는
     * 스캔한 바이트로 과금하므로 끝까지 읽어도 과금이 늘지 않는다(page 왕복만 는다).
     */
    private LoadedSlice streamCheckMaterializeBigQuery(DbSource dbConnection, String workflowId,
            String userId, Extraction extraction, ExecutableSql sql, SqlExecutor.RowBatchHandler viewSink) {
        return streamCheckMaterializeReported("BigQuery", dbConnection, workflowId, userId, extraction, viewSink,
                clearance -> sqlExecutor.openBigQueryFederationRead(sql, dbConnection, clearance), sql);
    }

    /**
     * Salesforce main-source 추출 — BigQuery 와 같은 2단계다. 첫 page 의 {@code totalSize} 가 결과 전체 행 수라 넘칠 것이
     * 확정된 적재는 시작하지 않는다. page 를 끝까지 받는 것은 page 마다 org 의 API 호출 하나다.
     */
    private LoadedSlice streamCheckMaterializeSalesforce(DbSource dbConnection, String workflowId,
            String userId, Extraction extraction, ExecutableSql sql, SqlExecutor.RowBatchHandler viewSink) {
        return streamCheckMaterializeReported("Salesforce", dbConnection, workflowId, userId, extraction, viewSink,
                clearance -> sqlExecutor.openSalesforceFederationRead(sql, dbConnection, clearance), sql);
    }

    private LoadedSlice streamCheckMaterializeReported(String source, DbSource dbConnection, String workflowId,
            String userId, Extraction extraction, SqlExecutor.RowBatchHandler viewSink,
            Function<ExecutionClearance, FederationRead> opener, ExecutableSql sql) {
        int max = federationSubstrate.getSliceMaxRows();
        return gateExtraction(dbConnection, workflowId, userId, sql, extraction.loadName(), clearance -> {
            FederationRead read = convertingFailure(workflowId, extraction,
                    source + " 추출 실패", () -> opener.apply(clearance));
            boolean refuseUpfront = max > 0 && read.totalRows() > max;
            if (refuseUpfront) {
                log.info("[federation] bounded-refuse({}, 사전 판정) - workflowId={}, load={}, rows={}",
                        source, workflowId, extraction.loadName(), read.totalRows());
                // 적재가 없으면 조회 갈래는 일반 조회와 같다 — 보관 창·표본이 차면 남은 page 를 받지 않을 수 있다. 적재는 시작조차
                // 안 하므로 tee 도 세우지 않는다.
                convertingFailure(workflowId, extraction, source + " 추출 조회 갈래 실패", () -> {
                    if (viewSink != null) {
                        read.drainTo(SLICE_FETCH_BATCH, viewSink);
                    }
                    return null;
                });
                return LoadedSlice.refused(extraction.loadName(), read.columns(), read.totalRows(),
                        formatSliceTooLarge(extraction, max, read.totalRows()));
            }
            return teeAndLoad(workflowId, extraction, max, viewSink, source + " 추출 stream-적재 실패",
                    sink -> read.streamTo(SLICE_FETCH_BATCH, sink));
        });
    }

    @FunctionalInterface
    private interface ThrowingRead {
        long read(SliceTeeSink sink) throws Exception;
    }

    @FunctionalInterface
    private interface ThrowingCall<T> {
        T call() throws Exception;
    }

    /** tee 를 세워 읽기를 흘리고 판정한다. 읽기가 끝나면 어떻게 끝나든 적재 sink 를 닫는다. */
    private LoadedSlice teeAndLoad(String workflowId, Extraction extraction, int max,
            SqlExecutor.RowBatchHandler viewSink, String failure, ThrowingRead read) {
        SliceTeeSink sink = openTee(workflowId, extraction, max, viewSink);
        try {
            return convertingFailure(workflowId, extraction, failure,
                    () -> teeOutcome(workflowId, extraction, max, read.read(sink), sink));
        } finally {
            sink.close();
        }
    }

    // FederationException 은 이미 의미가 정해져 있어 그대로 올리고, 그 밖의 실패만 원인을 실어 EXTRACTION_FAILED 로 바꾼다.
    private <T> T convertingFailure(String workflowId, Extraction extraction, String failure,
            ThrowingCall<T> body) {
        try {
            return body.call();
        } catch (FederationException e) {
            throw e;
        } catch (Exception e) {
            logExtractionFailure(workflowId, extraction, failure, e);
            throw new FederationException(FederationException.Kind.EXTRACTION_FAILED, e.getMessage(), e);
        }
    }

    // DB 거부 원문은 문장 조각과 조건 값을 되풀이한다 — 로그에는 원인 type·SQLState·길이만 남기고, 원문은 올리는 예외에만 싣는다.
    private static void logExtractionFailure(String workflowId, Extraction extraction, String failure, Throwable e) {
        SQLException sqlError = null;
        StringJoiner causes = new StringJoiner("<");
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            causes.add(t.getClass().getSimpleName());
            if (sqlError == null && t instanceof SQLException se) {
                sqlError = se;
            }
        }
        log.info("[federation] {} - workflowId={}, load={}: 원문 생략 (chars={}, sqlState={}, causes={})",
                failure, workflowId, extraction.loadName(), e.getMessage() == null ? 0 : e.getMessage().length(),
                sqlError == null ? null : sqlError.getSQLState(), causes);
    }

    /**
     * 적재 sink 를 열어 tee 를 세운다. 동시 Query Scope 상한에 걸리면 조회 갈래가 있을 때만 적재 없이
     * 간다 — 적재가 막혔다고 조회까지 잃지 않는다. 조회 갈래가 없으면 읽을 까닭이 없어 그대로 올린다.
     */
    private SliceTeeSink openTee(String workflowId, Extraction extraction, int max,
            SqlExecutor.RowBatchHandler viewSink) {
        try {
            return new SliceTeeSink(federationSubstrate.openSliceSink(workflowId, extraction.loadName()),
                    max, viewSink);
        } catch (FederationScopeLimitException e) {
            if (viewSink == null) {
                throw e;
            }
            log.info("[federation] 적재 불가(동시 Query Scope 상한) — 조회만 진행 - workflowId={}, load={}",
                    workflowId, extraction.loadName());
            return SliceTeeSink.withoutLoad(max, viewSink, e);
        }
    }

    /** tee 가 끝까지 흐른 뒤의 판정 — 행 수는 이미 정확하다. 적재를 잃은 사유가 한도 초과보다 먼저다. */
    private static LoadedSlice teeOutcome(String workflowId, Extraction extraction, int max, long rows,
            SliceTeeSink sink) {
        Exception lost = sink.loadLost();
        if (lost != null) {
            log.info("[federation] 적재 거부(substrate 가 받지 못함) - workflowId={}, load={}, rows={}, err={}",
                    workflowId, extraction.loadName(), rows, lost.getMessage());
            String reason = lost instanceof FederationScopeLimitException
                    ? formatScopeLimit(extraction, lost.getMessage())
                    : formatSubstrateFull(extraction, rows);
            return LoadedSlice.refused(extraction.loadName(), sink.columns(), rows, reason);
        }
        if (sink.overflowed()) {
            log.info("[federation] bounded-refuse(streaming) - workflowId={}, load={}, rows={}",
                    workflowId, extraction.loadName(), rows);
            return LoadedSlice.refused(extraction.loadName(), sink.columns(), rows,
                    formatSliceTooLarge(extraction, max, rows));
        }
        return LoadedSlice.loaded(extraction.loadName(), sink.columns(), rows);
    }

    /**
     * 한 번의 읽기를 적재와 조회로 갈라 먹이는 tee. 적재 sink 는 한도까지만 받고, 조회 sink 는
     * 끝까지 받는다 — 조회에는 한도가 없다.
     *
     * <p><b>함정 — 순서가 계약이다.</b> 적재 sink 를 먼저 먹인다. 조회 sink 의 역Code Mapping 이 batch 를
     * <i>제자리에서</i> 변형하므로(코드값 → 라벨) 뒤집으면 substrate 에 라벨이 적재돼 조립의 조인 키가
     * 틀어진다. 이 순서가 성립하는 근거는 적재 sink 가 {@code accept} 안에서 INSERT 를 끝내고 batch
     * 참조를 들고 있지 않다는 것이다 — 그 계약이 깨지면 조회 갈래에 행 복사가 필요해진다.
     *
     * <p>한도를 넘는 batch 는 <b>통째로</b> 안 넣는다. 어차피 호출자가 drop 할 적재에 INSERT 를 더
     * 하지 않는다는 뜻이고, 부분 batch 를 넣고 말고가 결과를 바꾸지 않는다.
     *
     * <p>substrate 가 한도 전에 바닥나면(메모리·spill 디스크) 그 뒤로 적재 sink 만 안 먹이고 조회는
     * 끝까지 흐른다 — 한도는 적재를 묶지 조회를 묶지 않는다. 그 밖의 적재 실패는 그대로 올린다.
     */
    static final class SliceTeeSink implements FederationSliceSink {
        // 오류 종류 코드가 없어 문구로 가른다. 함정: 머리말("Out of Memory Error")만 보면 놓친다 — 자동 커밋 중에
        // 나면 "TransactionContext Error: Failed to commit: failed to offload data block ..." 으로 감싸여 온다.
        // spill 디스크 자체가 찬 것은 OS 문구로만 드러난다.
        private static final List<String> SUBSTRATE_EXHAUSTED = List.of(
                "out of memory", "failed to offload", "could not allocate block", "failed to allocate",
                "no space left on device");

        private final FederationSliceSink load;
        private final int max;
        private final SqlExecutor.RowBatchHandler view;
        private List<ColumnHeader> columns = List.of();
        private long total;
        private boolean overflowed;
        private Exception loadLost;

        /**
         * @param load 적재 sink. <b>null 이면 적재를 시작조차 안 한다</b> — 넘칠 것이 이미 확정이라
         *             호출자가 sink 를 안 연 경우이며, 처음부터 overflow 로 본다(조회 갈래만 흐른다)
         */
        SliceTeeSink(FederationSliceSink load, int max, SqlExecutor.RowBatchHandler view) {
            this.load = load;
            this.max = max;
            this.view = view;
            this.overflowed = load == null;
        }

        /** 적재를 받을 substrate 가 없을 때 — 조회 갈래만 흐르고 {@code why} 가 적재를 잃은 사유로 남는다. */
        static SliceTeeSink withoutLoad(int max, SqlExecutor.RowBatchHandler view, Exception why) {
            SliceTeeSink tee = new SliceTeeSink(null, max, view);
            tee.overflowed = false;
            tee.loadLost = why;
            return tee;
        }

        List<ColumnHeader> columns() {
            return columns;
        }

        long total() {
            return total;
        }

        boolean overflowed() {
            return overflowed;
        }

        /** substrate 가 받지 못해 적재를 그만둔 사유. {@code null} 이면 적재는 한도 판정대로 갔다. */
        Exception loadLost() {
            return loadLost;
        }

        private boolean feedingLoad() {
            return load != null && !overflowed && loadLost == null;
        }

        @Override
        public void open(List<ColumnHeader> cols) throws SQLException {
            this.columns = cols == null ? List.of() : List.copyOf(cols);
            if (feedingLoad()) {
                try {
                    load.open(cols);
                } catch (SQLException e) {
                    loseLoad(e);
                }
            }
            if (view != null) {
                run(() -> view.onHeader(columns));
            }
        }

        @Override
        public void accept(List<Object[]> batch) throws SQLException {
            if (batch == null || batch.isEmpty()) {
                return;
            }
            if (!overflowed && max > 0 && total + batch.size() > max) {
                overflowed = true;
            }
            if (feedingLoad()) {
                try {
                    load.accept(batch);
                } catch (SQLException e) {
                    loseLoad(e);
                }
            }
            total += batch.size();
            if (view != null) {
                run(() -> view.onBatch(batch));  // ← 적재 뒤. 여기서 batch 가 제자리 변형된다.
            }
        }

        @Override
        public void close() {
            if (load != null) {
                load.close();
            }
        }

        // 조회 갈래가 없으면 끝까지 읽을 까닭이 없다 — 종전대로 추출 실패로 올린다. 이미 들어간 행은
        // 호출자가 drop 한다.
        private void loseLoad(SQLException e) throws SQLException {
            if (view == null || !substrateExhausted(e)) {
                throw e;
            }
            loadLost = e;
        }

        private static boolean substrateExhausted(SQLException e) {
            String msg = e.getMessage();
            if (msg == null) {
                return false;
            }
            String lower = msg.toLowerCase(Locale.ROOT);
            return SUBSTRATE_EXHAUSTED.stream().anyMatch(lower::contains);
        }

        private interface Step {
            void run() throws Exception;
        }

        /** 조회 갈래의 checked 예외를 적재 sink 계약(SQLException)에 섞지 않고 올린다. */
        private static void run(Step step) {
            try {
                step.run();
            } catch (RuntimeException e) {
                throw e;
            } catch (Exception e) {
                throw new IllegalStateException("조회 갈래 sink 실패: " + e.getMessage(), e);
            }
        }
    }

    /**
     * 한도 초과 거부 메시지 — 이것은 질의의 최종 답이 아니라 <b>재작성 신호</b>다. 그래서
     * 물리 어휘가 아니라 "어느 것을 얼마나 끌어오려 했나" 만 말하고, 좁히라는 방향을 덧붙인다.
     * {@code observedRows} 는 조회 갈래가 끝까지 센 실수다.
     */
    private static String formatSliceTooLarge(Extraction extraction, int max, long observedRows) {
        return String.format(
                "%s 조회 결과 %d행이 보관 한도 %d행을 넘어 보관하지 않았습니다."
                + " 조회 결과 자체는 아래에 그대로 있습니다 — 다음 문장에서 이 결과를 합치려면"
                + " 조건을 더 좁혀 다시 조회하세요.",
                refusedSubject(extraction), observedRows, max);
    }

    /** substrate(메모리·spill 디스크)가 한도 전에 바닥난 경우 — 행 수는 조회 갈래가 끝까지 센 실수다. */
    private static String formatSubstrateFull(Extraction extraction, long rows) {
        return String.format(
                "%s 조회 결과 %d행을 보관하던 중 보관 공간이 바닥나 보관하지 않았습니다."
                + " 조회 결과 자체는 아래에 그대로 있습니다 — 다음 문장에서 이 결과를 합치려면"
                + " 조건을 더 좁히거나 필요한 컬럼만 골라 다시 조회하세요.",
                refusedSubject(extraction), rows);
    }

    private static String formatScopeLimit(Extraction extraction, String scopeLimitMessage) {
        return String.format("%s 조회 결과를 보관하지 않았습니다 — %s 조회 결과 자체는 아래에 그대로 있습니다.",
                refusedSubject(extraction), scopeLimitMessage);
    }

    // 거부된 추출은 적재가 없어 agent 는 그 적재명을 본 적이 없다 — agent 가 Extraction SQL 에 쓴 semantic table 이름으로 부른다.
    // semantic table 을 짚지 않은 추출만 적재명으로 남는다.
    private static String refusedSubject(Extraction extraction) {
        List<String> names = new ArrayList<>();
        if (extraction.semanticTableName() != null) {
            names.add(extraction.semanticTableName());
        }
        if (extraction.semanticTableByTable() != null) {
            for (String name : extraction.semanticTableByTable().values()) {
                if (name != null && names.stream().noneMatch(name::equalsIgnoreCase)) {
                    names.add(name);
                }
            }
        }
        return names.isEmpty() ? extraction.loadName() : String.join(", ", names);
    }

    // 참조 이름에는 FROM 의 테이블 함수도 이름으로 든다(`range(0, 49) r(n)` → range). 조립은 언제나 substrate(DuckDB)에서 도니 함수 호출은
    // 소스 표가 아닌데, 그것을 보관되지 않은 표로 보면 미래 날짜를 만드는 문장이 "섞였다" 로 막힌다. 두 가지는 전처럼 참조로 남는다:
    // 인자 안에서 표를 읽는 호출(참조 이름이 안쪽 표를 싣지 않아 빼면 섞인 문장이 조립으로 간다)과 substrate 의 카탈로그·설정을 읽는
    // 시스템 함수(duckdb_·pragma_). 파일을 읽는 함수는 substrate 가 설정으로 막는다. 같은 이름의 표를 따로 읽으면 그 이름은 표다.
    static Set<String> withoutTableFunctions(Set<String> references, String sql) {
        if (references.isEmpty()) {
            return references;
        }
        Set<String> functions = new LinkedHashSet<>();
        Set<String> named = new LinkedHashSet<>();
        try {
            for (Table table : SqlAst.parseOne(sql, Dialect.of("duckdb")).findAll(Table.class)) {
                String name = table.name() == null ? "" : table.name().toLowerCase(Locale.ROOT);
                if (table.identifier() == null && table.node("this") instanceof Anonymous call && table.node("db") == null
                        && !name.startsWith("duckdb_") && !name.startsWith("pragma_")
                        && call.findAll(Table.class).isEmpty()) {
                    functions.add(name);
                } else {
                    named.add(name);
                }
            }
        } catch (RuntimeException e) {
            return references;
        }
        functions.removeAll(named);
        if (functions.isEmpty()) {
            return references;
        }
        Set<String> out = new LinkedHashSet<>();
        for (String reference : references) {
            if (reference == null || !functions.contains(reference.toLowerCase(Locale.ROOT))) {
                out.add(reference);
            }
        }
        return out;
    }

    /**
     * analyze 결과에서 참조 테이블 이름 집합 추출 (SQL 분석 references).
     */
    private static Set<String> tableRefsFrom(AnalyzeSqlResult result) {
        if (result == null || result.getReferences() == null) {
            return Set.of();
        }
        return new LinkedHashSet<>(result.getReferences().tables());
    }
}

package com.daquv.quvi.service.sql;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.util.PromptDates;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.VersionSettingService;
import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.analyze.ExpressionRejection;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;
import com.daquv.quvi.service.sql.rule.StatementRules;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.Async;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingService;

import com.fasterxml.jackson.databind.JsonNode;

import lombok.extern.slf4j.Slf4j;

/**
 * Semantic SQL 을 실행 가능한 문장으로 바꾸는 <b>단 하나의 관문</b>.
 *
 * <p>문구를 바꾸는 변환은 넷이고 순서가 고정이다 — <b>포맷 치환 → 이름 해소 → 암호화
 * 표시 → 권한 셰이핑</b>. 암호화 표시는 PROXY 연결에서만 걸린다({@link EncWrapper}). 조건의 값은 쓴 그대로
 * 나간다 — 코드값은 쓰는 쪽이 {@code RetrieveCodeMapping} 으로 찾아 쓴다. 그 앞에 문구를 바꾸지 않는 둘이 붙는다:
 * 소스 판정(어느 연결·어느 방언인가)이 맨 앞이고, 읽기 전용 판정({@link SqlReadOnlyGuard})이 권한 셰이핑 바로 앞이다.
 *
 * <p><b>왜 두 국면인가</b>: 호출자가 이름 해소 결과(참조 테이블·별칭 대응·유도된 소스)를 보고
 * 자기 일을 한 뒤에야 실행으로 갈 수 있다 — 적재명 유도, 행 상한, 표시용 stash 가
 * 전부 그 사이에 산다. 그래서 {@link #rewrite}(앞 둘) 와 {@link #toExecutable}(뒤 둘) 로 나누고,
 * 뒤쪽이 앞쪽의 결과를 <b>인자로 요구</b>한다 — 순서를 건너뛸 방법이 타입에 없다.
 *
 * <p><b>왜 권한 셰이핑이 맨 뒤인가</b>: 앞 둘은 멱등이라 두 번 걸려도 같지만, 셰이핑은 정확히 한
 * 번이어야 하고 그 결과물은 값을 채우지 않은 자리를 담을 수 있어 다시 파싱되지 않는다. 뒤에 무엇을
 * 두든 그 무엇이 깨진다. 암호화 표시도 멱등이 아니라(이미 감싼 값은 거부한다) 저장물에는 감싸기 전
 * 본문({@link Executable#unshapedSql})이 남는다. 맨 뒤인 것은 <b>꽂기</b>다 — 꽂힐 규칙 조각은 셰이핑 안에서
 * 꽂기 전에 이름 해소·암호화 표시를 따로 거친다({@link AccessShaper}).
 *
 * <p><b>함정</b>: 읽기 전용 판정을 셰이핑 뒤로 옮기지 말 것 — 셰이핑본은 placeholder 를 담아
 * 재파싱이 안 된다. 반대로 셰이핑을 이름 해소 앞으로 옮기지도 말 것 — 규칙이 치환 전 이름에
 * 걸려, 실제로 나가는 문장에는 아무 근거가 없게 된다.
 */
@Slf4j
@Service
public class SemanticSqlGateway {

    private final SqlServiceFactory sqlServiceFactory;
    private final SlVersionService slVersionService;
    private final SemanticService semanticService;
    private final ExecutionUniverseResolver universeResolver;
    private final SqlSourceRouter sqlSourceRouter;
    private final StatementTargetResolver statementTargetResolver;
    private final AccessShapingService accessShapingService;
    /** null 이면 Version 설정을 읽을 수 없다 — 제품 기본값(거부)으로 판정한다. */
    private final VersionSettingService versionSettingService;
    /** 포맷 치환의 "오늘" — 시간대까지 이 clock 의 것을 쓴다. */
    private final Clock clock;
    /** null 이면 Salesforce 의 관계 경로를 따라갈 수 없다 — semantic schema 판정이 그 경로를 밖으로 본다. */
    private final SalesforceService salesforceService;

    @Autowired
    public SemanticSqlGateway(SqlServiceFactory sqlServiceFactory, SlVersionService slVersionService,
            SemanticService semanticService, ExecutionUniverseResolver universeResolver,
            SqlSourceRouter sqlSourceRouter, StatementTargetResolver statementTargetResolver,
            AccessShapingService accessShapingService, VersionSettingService versionSettingService,
            SalesforceService salesforceService) {
        this(sqlServiceFactory, slVersionService, semanticService, universeResolver, sqlSourceRouter,
                statementTargetResolver, accessShapingService, versionSettingService,
                Clock.system(PromptDates.zone()), salesforceService);
    }

    public SemanticSqlGateway(SqlServiceFactory sqlServiceFactory, SlVersionService slVersionService,
            SemanticService semanticService, ExecutionUniverseResolver universeResolver,
            SqlSourceRouter sqlSourceRouter, StatementTargetResolver statementTargetResolver,
            AccessShapingService accessShapingService, VersionSettingService versionSettingService) {
        this(sqlServiceFactory, slVersionService, semanticService, universeResolver, sqlSourceRouter,
                statementTargetResolver, accessShapingService, versionSettingService,
                Clock.system(PromptDates.zone()), null);
    }

    SemanticSqlGateway(SqlServiceFactory sqlServiceFactory, SlVersionService slVersionService,
            SemanticService semanticService, ExecutionUniverseResolver universeResolver,
            SqlSourceRouter sqlSourceRouter, StatementTargetResolver statementTargetResolver,
            AccessShapingService accessShapingService, VersionSettingService versionSettingService, Clock clock) {
        this(sqlServiceFactory, slVersionService, semanticService, universeResolver, sqlSourceRouter,
                statementTargetResolver, accessShapingService, versionSettingService, clock, null);
    }

    private SemanticSqlGateway(SqlServiceFactory sqlServiceFactory, SlVersionService slVersionService,
            SemanticService semanticService, ExecutionUniverseResolver universeResolver,
            SqlSourceRouter sqlSourceRouter, StatementTargetResolver statementTargetResolver,
            AccessShapingService accessShapingService, VersionSettingService versionSettingService, Clock clock,
            SalesforceService salesforceService) {
        this.salesforceService = salesforceService;
        this.sqlServiceFactory = sqlServiceFactory;
        this.slVersionService = slVersionService;
        this.semanticService = semanticService;
        this.universeResolver = universeResolver;
        this.sqlSourceRouter = sqlSourceRouter;
        this.statementTargetResolver = statementTargetResolver;
        this.accessShapingService = accessShapingService;
        this.versionSettingService = versionSettingService;
        this.clock = clock;
    }

    /**
     * 앞 둘을 마친 문장과, 그 과정에서 알게 된 것들.
     *
     * @param sql             포맷 치환·이름 해소를 마친 문장. 아무것도 안 바뀌었으면 원문 그대로다
     * @param rejectReason    소스 판정 거부 사유. {@code null} 이 아니면 {@code sql} 을 실행하지 않는다
     * @param rewrites        표시 전용 변환 내역(포맷·이름 두 층). 판정에 관여하지 않는다
     * @param names           이름 해소가 실제로 바꾼 자리
     * @param maskingAliasTrace Masking 판정이 읽는 되짚기 — 함수·CASE 를 거친 자리가 빠진 {@code selectAliasTrace}.
     *                        {@code SensitiveMasker}·{@code MaskedValueRegistry} 에는 이것만 넘긴다
     * @param selectSourceTables 결과 헤더(소문자) → 그 컬럼이 속한 실테이블. 소속을 단정한 헤더만 있다.
     *                        테이블 이름만이라 어느 소스의 것인지는 {@code route} 와 짝지어 읽는다
     * @param tableReferences 최종 문장이 짚는 테이블들. 적재명 유도가 이것을 쓴다
     * @param firstPass       1차 분석 결과 — 절별 분해 표시의 원천(치환 전 문장 기준). 참조와 절별 분해의 table·column 은
     *                        semantic 이름으로 접혀 있다
     * @param route           참조 semantic table 이 유도한 소스
     * @param target          그 소스의 실행 자원. {@code connection()} 이 이 문장이 실제로 갈 곳이다
     * @param concatenations  이어 붙인 결과 헤더와 문장이 같다고 건 컬럼 쌍 — 역매핑이 조합 코드를 알아보는 재료
     * @param valueSources    결과 헤더(소문자) → 그 값이 나오는 원본 컬럼들 — API 응답에 싣는 마스킹 정책명 판정용
     * @param lineageAliasTrace 적재 계보가 읽는 되짚기 — simple CASE 까지 빠진 {@code selectAliasTrace}. 추출을 적재할 때
     *                        계보로는 이것만 넘긴다
     * @param tableDenied     이름 해소·소스 판정이 거부할 문장이 닫힌 semantic table 도 읽어 테이블 거부로 앞서 답하는 것. {@code true}
     *                        면 {@code rejectReason} 은 비고, {@link #toExecutable} 이 그 거부를 낸다
     */
    public record Rewritten(String sql, String rejectReason, List<ExecutionRewrite> rewrites,
            List<SqlAnalysisService.AppliedRewrite> names,
            Map<String, String> selectAliasTrace, Map<String, String> maskingAliasTrace,
            Map<String, String> selectSourceTables,
            Set<String> tableReferences,
            AnalyzeSqlResult firstPass, SqlSourceRouter.Route route,
            StatementTargetResolver.Target target, SelectAliasTrace.Concatenations concatenations,
            Map<String, List<String>> valueSources, Map<String, String> lineageAliasTrace,
            boolean tableDenied) {

        public Rewritten(String sql, String rejectReason, List<ExecutionRewrite> rewrites,
                List<SqlAnalysisService.AppliedRewrite> names,
                Map<String, String> selectAliasTrace, Map<String, String> maskingAliasTrace,
                Map<String, String> selectSourceTables,
                Set<String> tableReferences,
                AnalyzeSqlResult firstPass, SqlSourceRouter.Route route,
                StatementTargetResolver.Target target, SelectAliasTrace.Concatenations concatenations,
                Map<String, List<String>> valueSources, Map<String, String> lineageAliasTrace) {
            this(sql, rejectReason, rewrites, names, selectAliasTrace, maskingAliasTrace, selectSourceTables,
                    tableReferences, firstPass, route, target, concatenations, valueSources, lineageAliasTrace, false);
        }

        public Rewritten(String sql, String rejectReason, List<ExecutionRewrite> rewrites,
                List<SqlAnalysisService.AppliedRewrite> names,
                Map<String, String> selectAliasTrace, Map<String, String> maskingAliasTrace,
                Map<String, String> selectSourceTables,
                Set<String> tableReferences,
                AnalyzeSqlResult firstPass, SqlSourceRouter.Route route,
                StatementTargetResolver.Target target, SelectAliasTrace.Concatenations concatenations) {
            this(sql, rejectReason, rewrites, names, selectAliasTrace, maskingAliasTrace, selectSourceTables,
                    tableReferences, firstPass, route, target, concatenations, Map.of(), Map.of(), false);
        }

        /** 되짚기 없는 문장 — Masking 되짚기도 비어 결과 컬럼은 fail-closed 로 판정된다. */
        public Rewritten(String sql, String rejectReason, List<ExecutionRewrite> rewrites,
                List<SqlAnalysisService.AppliedRewrite> names,
                Map<String, String> selectAliasTrace, Map<String, String> selectSourceTables,
                Set<String> tableReferences,
                AnalyzeSqlResult firstPass, SqlSourceRouter.Route route,
                StatementTargetResolver.Target target) {
            this(sql, rejectReason, rewrites, names, selectAliasTrace, Map.of(), selectSourceTables,
                    tableReferences, firstPass, route, target, SelectAliasTrace.Concatenations.NONE);
        }

        /** {@code EXPRESSION('name')} 을 펴지 못해 거부한 것이면 그 까닭, 아니면 null. */
        public ExpressionRejection expressionRejection() {
            return firstPass == null ? null : firstPass.getExpressionRejection();
        }

        public Rewritten {
            concatenations = concatenations == null ? SelectAliasTrace.Concatenations.NONE : concatenations;
            rewrites = rewrites == null ? List.of() : List.copyOf(rewrites);
            names = names == null ? List.of() : List.copyOf(names);
            selectAliasTrace = selectAliasTrace == null ? Map.of() : selectAliasTrace;
            maskingAliasTrace = maskingAliasTrace == null ? Map.of() : maskingAliasTrace;
            selectSourceTables = selectSourceTables == null ? Map.of() : selectSourceTables;
            valueSources = valueSources == null ? Map.of() : valueSources;
            lineageAliasTrace = lineageAliasTrace == null ? Map.of() : lineageAliasTrace;
            tableReferences = tableReferences == null ? Set.of() : Set.copyOf(tableReferences);
        }

        public boolean rejected() {
            return rejectReason != null;
        }

        public DbSource connection() {
            return target == null ? null : target.connection();
        }

        public SqlAnalysisService analysis() {
            return target == null ? null : target.sqlAnalysis();
        }
    }

    /**
     * 뒤 둘까지 마친 결과. {@code sql} 이 비어 있지 않다면 그 문장은 넷을 전부 거쳤다.
     *
     * <p>거부를 예외가 아니라 값으로 돌려주는 이유: 거부를 알리는 방식이 표면마다 다르다 —
     * 에이전트는 자기교정할 수 있게 도구 응답으로 되돌려야 하고, 화면은 그대로 에러여야 한다.
     *
     * @param compileError   읽기 전용·단일 문장 판정에 걸린 사유. 권한 거부와 구분한다 — 앞엣것은
     *                       문장을 고치면 풀리고 뒤엣것은 아니다
     * @param unshapedSql    셰이핑 직전 본문. 저장물이 보관하는 것이 이것이다(셰이핑본이 아니다)
     * @param accessTableDenied 거부의 원인이 {@code deny} 규칙이다 — 이 요청자에게 그 semantic table 이 닫혀 있다.
     *                       {@code deniedColumns} 와 마찬가지로 응답 <b>등급</b>을 가르는 표식이고,
     *                       어느 테이블이었는지는 여기에도 사유에도 실리지 않는다
     * @param outputColumns  판정이 읽어 낸 출력 컬럼 — 실행 없는 모드의 미리보기 뼈대
     * @param semanticSchemaRefusal 문장이 semantic schema 밖을 짚어 거부했으면 그 까닭. 권한 거부와 다른 등급이다 — 이것은 문장을
     *                       고치면 풀린다
     * @param knownColumnLists {@code accessRules} 의 열 규칙 중 보이는 목록을 quvi-data 가 안 것. 여기 없는 열 규칙은 목록을 모르는
     *                       것으로 읽힌다
     * @param starMaskingTrace {@code *} 가 내는 컬럼까지 되짚은 Masking 되짚기. {@code *} 가 없거나 되짚지 못했으면 {@code null} —
     *                       읽는 자리는 {@link #loadMaskingTrace}
     */
    public record Executable(ExecutableSql sql, String compileError,
            boolean accessRejected, String accessRejectReason, List<String> deniedColumns,
            boolean accessTableDenied, boolean accessApplied, List<ExecutionRewrite> rewrites,
            List<AccessShaper.AppliedRule> accessRules, List<String> accessPlaceholders,
            Set<String> distortionContexts, String unshapedSql, List<String> outputColumns,
            SemanticSchemaRefusal semanticSchemaRefusal, List<AccessShaper.KnownColumnList> knownColumnLists,
            Map<String, String> starMaskingTrace) {

        public Executable(ExecutableSql sql, String compileError,
                boolean accessRejected, String accessRejectReason, List<String> deniedColumns,
                boolean accessTableDenied, boolean accessApplied, List<ExecutionRewrite> rewrites,
                List<AccessShaper.AppliedRule> accessRules, List<String> accessPlaceholders,
                Set<String> distortionContexts, String unshapedSql, List<String> outputColumns) {
            this(sql, compileError, accessRejected, accessRejectReason, deniedColumns, accessTableDenied,
                    accessApplied, rewrites, accessRules, accessPlaceholders, distortionContexts, unshapedSql,
                    outputColumns, null);
        }

        public Executable(ExecutableSql sql, String compileError,
                boolean accessRejected, String accessRejectReason, List<String> deniedColumns,
                boolean accessTableDenied, boolean accessApplied, List<ExecutionRewrite> rewrites,
                List<AccessShaper.AppliedRule> accessRules, List<String> accessPlaceholders,
                Set<String> distortionContexts, String unshapedSql, List<String> outputColumns,
                SemanticSchemaRefusal semanticSchemaRefusal) {
            this(sql, compileError, accessRejected, accessRejectReason, deniedColumns, accessTableDenied,
                    accessApplied, rewrites, accessRules, accessPlaceholders, distortionContexts, unshapedSql,
                    outputColumns, semanticSchemaRefusal, List.of(), null);
        }

        public Executable(ExecutableSql sql, String compileError,
                boolean accessRejected, String accessRejectReason, List<String> deniedColumns,
                boolean accessTableDenied, boolean accessApplied, List<ExecutionRewrite> rewrites,
                List<AccessShaper.AppliedRule> accessRules, List<String> accessPlaceholders,
                Set<String> distortionContexts, String unshapedSql, List<String> outputColumns,
                SemanticSchemaRefusal semanticSchemaRefusal, List<AccessShaper.KnownColumnList> knownColumnLists) {
            this(sql, compileError, accessRejected, accessRejectReason, deniedColumns, accessTableDenied,
                    accessApplied, rewrites, accessRules, accessPlaceholders, distortionContexts, unshapedSql,
                    outputColumns, semanticSchemaRefusal, knownColumnLists, null);
        }

        static Executable passed(ExecutableSql sql, boolean accessApplied, List<ExecutionRewrite> rewrites,
                List<AccessShaper.AppliedRule> accessRules, List<AccessShaper.KnownColumnList> knownColumnLists,
                List<String> accessPlaceholders, Set<String> distortionContexts, String unshapedSql,
                List<String> outputColumns, Map<String, String> starMaskingTrace) {
            return new Executable(sql, null, false, null, List.of(), false, accessApplied, rewrites, accessRules,
                    accessPlaceholders, distortionContexts, unshapedSql, outputColumns, null, knownColumnLists,
                    starMaskingTrace);
        }

        static Executable compileRejected(String reason, List<ExecutionRewrite> rewrites, String unshapedSql,
                List<String> outputColumns) {
            return new Executable(null, reason, false, null, List.of(), false, false, rewrites, List.of(), List.of(),
                    Set.of(), unshapedSql, outputColumns, null);
        }

        static Executable accessRejected(String reason, List<String> deniedColumns, boolean tableDenied,
                List<ExecutionRewrite> rewrites, String unshapedSql, List<String> outputColumns) {
            return new Executable(null, null, true, reason, deniedColumns, tableDenied, false, rewrites, List.of(),
                    List.of(), Set.of(), unshapedSql, outputColumns, null);
        }

        static Executable outsideSemanticSchema(SemanticSchemaRefusal refusal, List<ExecutionRewrite> rewrites,
                String unshapedSql, List<String> outputColumns) {
            return new Executable(null, null, false, null, List.of(), false, false, rewrites, List.of(), List.of(),
                    Set.of(), unshapedSql, outputColumns, refusal);
        }

        public Executable {
            deniedColumns = deniedColumns == null ? List.of() : List.copyOf(deniedColumns);
            rewrites = rewrites == null ? List.of() : List.copyOf(rewrites);
            accessRules = accessRules == null ? List.of() : List.copyOf(accessRules);
            accessPlaceholders = accessPlaceholders == null ? List.of() : List.copyOf(accessPlaceholders);
            distortionContexts = distortionContexts == null ? Set.of() : Set.copyOf(distortionContexts);
            outputColumns = outputColumns == null ? List.of() : List.copyOf(outputColumns);
            knownColumnLists = knownColumnLists == null ? List.of() : List.copyOf(knownColumnLists);
        }

        public boolean rejected() {
            return compileError != null || accessRejected || semanticSchemaRefusal != null;
        }

        /**
         * 이 문장의 결과를 적재할 때 남길 Masking 되짚기 — {@code rewritten} 은 이 실행문을 낸 것이다. 문장 하나의 결과를 바로
         * 가리는 자리는 {@link Rewritten#maskingAliasTrace} 를 쓴다.
         */
        public Map<String, String> loadMaskingTrace(Rewritten rewritten) {
            return starMaskingTrace != null ? starMaskingTrace : rewritten.maskingAliasTrace();
        }

        /** 거부 사유 하나 — 표면이 한 문장으로 알릴 때. */
        public String rejectReason() {
            if (compileError != null) {
                return compileError;
            }
            return semanticSchemaRefusal != null ? semanticSchemaRefusal.message() : accessRejectReason;
        }
    }

    /** 앞쪽 — 소스 판정 · 포맷 치환 · 이름 해소. */
    public Rewritten rewrite(SemanticSqlRequest req) {
        return rewrite(req, false);
    }

    /**
     * 사람에게 물을 쓰기의 앞쪽 — 소스 판정은 쓰기 분해가 짚은 테이블로 한다. 여러 DB Source 를 짚거나 소스를 정할 수 없으면
     * 거부다. 쓰기의 이름 해소는 {@link PhysicalSqlGateway#postProcessWrite} 가 유도된 소스의 분석기로 한다.
     */
    public Rewritten rewriteWrite(SemanticSqlRequest req) {
        return rewrite(req, true);
    }

    private Rewritten rewrite(SemanticSqlRequest req, boolean write) {
        if (req.sql() == null || req.sql().isBlank()) {
            return new Rewritten(req.sql(), null, List.of(), List.of(), Map.of(),
                    Map.of(), Set.of(), null, emptyRoute(), fallbackTarget(req, null));
        }
        Long versionId = resolveVersionId(req);

        // ① 포맷 치환 — 실행 시점에 정해지는 자리를 먼저 메운다. 토큰이 없으면 no-op 이라
        //    어느 어휘의 문장에도 같은 값으로 걸 수 있다(고를 것이 없다는 뜻이다).
        GoldSqlTemplateResolver.Resolved formatted = GoldSqlTemplateResolver.resolveWithTrace(req.sql(), LocalDate.now(clock));

        StatementTargetResolver.Target fallback = fallbackTarget(req, versionId);
        SqlAnalysisService analysis = fallback.sqlAnalysis();
        Pass pass = resolveNames(formatted.sql(), analysis, req, null);
        if (expressionRejectionOf(pass) != null) {
            // 이름 해소의 거부 문구는 테이블 이름(같은 이름 후보의 schema 까지)을 싣는다 — 닫힌 table 이 낀 문장은 이름 없는
            // 테이블 거부가 앞선다.
            if (deniesTable(pass.sql(), fallback, req)) {
                return tableDeniedAhead(pass, formatted.rewrites(), fallback);
            }
            return expressionRejected(pass, analysis, fallback);
        }

        // ② 소스 판정 — 문구를 바꾸지 않지만 후처리의 전제다. 참조 테이블을 알아야 판정이 서므로
        //    한 번 풀어 본 뒤 좌표가 기본값과 다르면 그 방언으로 <b>다시 푼다</b>. 이름 해소는 문장을
        //    다시 찍으므로, 처음 쓴 방언으로 찍힌 문장을 다른 엔진에 보내면 그것이 곧 방언 번역이다.
        //    기본 방언이 문장을 읽지 못했으면 Universe 가 묶은 소스들의 방언으로 참조 테이블만 다시 읽는다 — 제 소스의
        //    방언으로만 읽히는 문장이 기본 소스의 문법 탓에 그 소스의 엔진에 닿기 전에 거부되면 안 된다.
        //    조회 분석기는 쓰기를 읽지 못한다 — 쓰기의 테이블은 울타리 판정이 읽는 그 쓰기 분해에서 온다.
        Set<String> tables = write ? tablesWritten(formatted.sql(), versionId, fallback.dialect())
                : pass.firstPass() != null ? pass.tables()
                : tablesReadInBoundDialects(formatted.sql(), versionId, fallback.dialect(), req);
        AtomicBoolean pinAsked = new AtomicBoolean();
        SqlSourceRouter.Route route = routeOf(versionId, tables, req, pinAsked);
        if (route.rejected()) {
            // 소스 판정 거부 문구는 semantic table 이름을 싣는다 — 닫힌 table 이 낀 문장은 이름 없는 테이블 거부가 앞선다.
            // 쓰기는 앞세우지 않는다 — 쓰기의 호출자는 테이블 거부를 읽지 않아, 앞세우면 여러 DB Source 를 짚은 쓰기가 거부
            // 없이 부른 자리의 소스로 간다.
            // 문장이 아니라 소스 판정이 푼 semantic table 로 묻는다 — 호출자의 연결 하나로 문장을 다시 읽으면 다른 DB Source 의
            // 닫힌 table 을 놓친다.
            if (!write && accessShapingService.deniesAnyOf(route.semanticTableNames(), shaperOf(fallback, req),
                    connectionOf(fallback, req), req.option(), req.logCtx(), req.attributes())) {
                return tableDeniedAhead(pass, formatted.rewrites(), fallback);
            }
            return rejected(route.rejectReason(), route, fallback);
        }
        StatementTargetResolver.Target target =
                statementTargetResolver.resolve(route.universeSourceId(), req.userId(), versionId, fallback);
        if (route.universeSourceId() != null && !target.resolved()) {
            log.info("[sl-route] 지목된 소스의 연결을 읽지 못함 - ctx: {}, tables={}",
                    req.logCtx(), route.semanticTableNames());
            return rejected("이 조회가 가리키는 테이블의 DB Source 연결을 찾을 수 없어 실행하지 않았습니다.",
                    route, fallback);
        }
        if (movedAway(req, target)) {
            log.info("[sl-route] 다른 소스의 semantic table 참조 — 옮겨 갈 수 없는 표면 - ctx: {}, tables={}",
                    req.logCtx(), route.semanticTableNames());
            // 소스의 정체(이름·좌표)는 담지 않는다 — 거부 문구는 의미 공간에만 산다.
            return rejected("이 조회가 가리키는 테이블은 지금 연결된 DB Source 에 없습니다. "
                    + "다른 DB Source 의 테이블은 대화로 질문해 주세요.", route, fallback);
        }
        // ③ statement rule — 판정받는 것은 쓴 그대로의 문장이다. 이름 해소가 `*` 를 컬럼 목록으로 펴므로 그 뒤에는 볼 수 없다.
        //    어느 DB Source 의 규칙인지는 소스 판정이 끝나야 알아서 여기다.
        String ruleViolation = StatementRules.check(connectionOf(target, req), formatted.sql());
        if (ruleViolation != null) {
            log.info("[statement-rule] 규칙 위반으로 거부 - ctx: {}", req.logCtx());
            return rejected(ruleViolation, route, fallback);
        }
        // 여러 소스에 있는 schema 없는 물리 이름은 1차 이름 해소가 적힌 그대로 둔다 — 호출자가 묶인 소스로 정해졌으면 그 소스 안에서
        // 다시 풀어야 그 소스의 테이블로 한정된다. 그대로 나가면 DB 가 session 기본 schema 에서 같은 이름을 찾는다.
        boolean otherAnalysis = target.sqlAnalysis() != null && target.sqlAnalysis() != fallback.sqlAnalysis();
        boolean narrowToSource = pinAsked.get() && route.universeSourceId() != null;
        if (otherAnalysis || narrowToSource) {
            if (otherAnalysis) {
                analysis = target.sqlAnalysis();
            }
            pass = resolveNames(formatted.sql(), analysis, req, narrowToSource ? route.universeSourceId() : null);
            if (expressionRejectionOf(pass) != null) {
                if (deniesTable(pass.sql(), target, req)) {
                    return tableDeniedAhead(pass, formatted.rewrites(), target);
                }
                return expressionRejected(pass, analysis, target);
            }
        }

        List<ExecutionRewrite> rewrites = new ArrayList<>(formatted.rewrites());
        rewrites.addAll(pass.rewrites());
        return new Rewritten(pass.sql(), null, rewrites, pass.names(),
                pass.selectAliasTrace(), pass.maskingAliasTrace(), pass.selectSourceTables(), pass.tables(),
                named(pass.firstPass(), analysis, route.universeSourceId()), route, target, pass.concatenations(),
                pass.valueSources(), pass.lineageAliasTrace());
    }

    /** 뒤쪽 — 읽기 전용 판정 · 암호화 표시 · 권한 셰이핑. {@code rewritten} 을 요구해 순서를 타입으로 잠근다. */
    public Executable toExecutable(Rewritten rewritten, SemanticSqlRequest req) {
        if (rewritten.rejected()) {
            throw new IllegalStateException("소스 판정에서 거부된 문장은 실행문이 될 수 없다: "
                    + rewritten.rejectReason());
        }
        if (rewritten.tableDenied()) {
            return Executable.accessRejected(AccessShaper.ShapeResult.TABLE_DENIED_REASON, List.of(), true,
                    rewritten.rewrites(), rewritten.sql(), List.of());
        }
        String sql = rewritten.sql();
        SqlReadOnlyGuard.Verdict verdict = SqlReadOnlyGuard.check(rewritten.analysis(), sql);
        if (!verdict.passed()) {
            // 판정을 못 한 것(분석기 고장)은 문장 거부와 같은 줄로 묻히면 안 된다 — 고장 난 밤엔 모든 질문이 여기로 온다.
            // 사유는 로그에 싣지 않는다 — 파싱 실패 사유는 파서가 멈춘 자리의 토큰(조건 값일 수 있다)을 되풀이한다.
            Integer sqlLength = sql != null ? sql.length() : null;
            if (verdict.analyzable()) {
                log.info("SQL 읽기 전용 판정 거부 - ctx: {} (sqlLength={})", req.logCtx(), sqlLength);
            } else {
                log.warn("SQL 읽기 전용 판정 불가 - ctx: {} (sqlLength={})", req.logCtx(), sqlLength);
            }
            return Executable.compileRejected(verdict.reason(), rewritten.rewrites(), sql, List.of());
        }

        // semantic schema 밖 판정 — 이름 해소 뒤, 암호화 표시·셰이핑 앞이다. 규칙 조각은 이 뒤에 꽂히므로 판정받지 않는다
        // (조각의 열은 셰이핑이 활성 열과 따로 대조한다).
        SemanticSchemaGuard.Verdict schema = judgeSemanticSchema(sql, rewritten, req);
        if (schema.unreadable() != null) {
            log.info("semantic schema 판정 불가 - ctx: {}", req.logCtx());
            return Executable.compileRejected(schema.unreadable(), rewritten.rewrites(), sql,
                    verdict.outputColumns());
        }
        if (schema.refusal() != null) {
            log.info("semantic schema 밖 참조 거부 - ctx: {}, code: {}, names: {}",
                    req.logCtx(), schema.refusal().code(), schema.refusal().names());
            return Executable.outsideSemanticSchema(schema.refusal(), rewritten.rewrites(), sql,
                    verdict.outputColumns());
        }
        sql = schema.sql();
        List<ExecutionRewrite> rewrites = new ArrayList<>(rewritten.rewrites());
        // 편 `*` 는 이름 해소의 일부다 — 목록에 없으면 실행된 열 목록이 어디서 왔는지 보일 곳이 없다.
        for (SemanticSchemaGuard.Spelled star : schema.spelled()) {
            rewrites.add(ExecutionRewrite.sl(star.written(), star.columns(), star.table()));
        }

        // 암호화 표시 — 문장을 고치면 풀리는 거부라 읽기 전용 판정과 같은 칸(compileError)으로 돌려준다.
        EncWrapper.Result enc = encWrap(sql, rewritten, req);
        if (enc.isRejected()) {
            // 테이블 거부는 셰이핑 안에서야 판정되지만 이 거부보다 앞선다 — 이 문구는 물리 테이블 이름을 싣는다.
            Optional<AccessShaping> denial = accessShapingService.tableDenial(sql, shaperOf(rewritten.target(), req),
                    connectionOf(rewritten.target(), req), req.option(), req.logCtx(), req.attributes(), req.userId());
            if (denial.isPresent()) {
                return Executable.accessRejected(denial.get().reason(), List.of(), true, rewrites, sql,
                        verdict.outputColumns());
            }
            // 사유는 로그에 싣지 않는다 — 파싱 실패 사유는 파서가 멈춘 자리의 토큰(조건 값일 수 있다)을 되풀이한다.
            log.info("암호화 컬럼 처리 거부 - ctx: {}", req.logCtx());
            return Executable.compileRejected(enc.rejection(), rewrites, sql, verdict.outputColumns());
        }
        String wrapped = enc.sql();

        AccessShaping shaping = shape(wrapped, rewritten, req);
        if (shaping.rejected()) {
            return Executable.accessRejected(
                    reasonOr(shaping.reason(), "Access Rule 때문에 이 조회를 실행할 수 없습니다."),
                    shaping.deniedColumns(), shaping.tableDenied(), rewrites, sql,
                    verdict.outputColumns());
        }
        // Access Rule 은 원문에 없던 조건을 덧붙이는 주입이라 앵커(from)가 없다 — 소비자가 SQL 밖에 나열한다.
        for (AccessShaper.AppliedRule rule : shaping.rules()) {
            if (rule.expression() != null && !rule.expression().isBlank()) {
                rewrites.add(ExecutionRewrite.accessRule(rule.expression(), rule.table()));
            }
        }
        // unshapedSql 은 감싸기 전 본문이다 — 저장물이 다시 이 관문을 지날 때 토큰이 든 문장은 거부된다.
        return Executable.passed(ExecutableSql.authored(shaping.sqlToExecute(wrapped), enc.toRequestParams(), wrapped),
                shaping.applied(), rewrites, shaping.rules(), shaping.knownColumnLists(), shaping.placeholders(),
                shaping.distortionContexts(), sql, verdict.outputColumns(), starMaskingTrace(sql, rewritten, req));
    }

    // 이름 해소의 되짚기는 `*` 를 펴기 전 문장의 것이라 그 컬럼이 없다. 적재는 실행된 문장(민감 컬럼을 이름으로 짚는다)으로
    // 닿았는지를 보므로, 되짚지 못한 채 남기면 평문 컬럼까지 통째로 가려진다.
    private static Map<String, String> starMaskingTrace(String sql, Rewritten rewritten, SemanticSqlRequest req) {
        AccessShaper shaper = shaperOf(rewritten.target(), req);
        if (shaper == null || rewritten.sql().indexOf('*') < 0) {
            return null;
        }
        String dialect = rewritten.target() != null && rewritten.target().dialect() != null
                ? rewritten.target().dialect() : dialectOf(req);
        try {
            return SelectAliasTrace.extractForMasking(
                    SqlAst.parseOne(sql, Dialect.of(dialect != null ? dialect : shaper.dialect())),
                    physicalColumnsByTable(shaper.manifest()));
        } catch (RuntimeException e) {
            log.warn("`*` 의 Masking 되짚기 실패 - ctx: {}, err: {}", req.logCtx(), e.getClass().getSimpleName());
            return null;
        }
    }

    private static Map<String, Set<String>> physicalColumnsByTable(Map<String, Object> manifest) {
        Map<String, Set<String>> byTable = new LinkedHashMap<>();
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return byTable;
        }
        for (Object entry : semanticTables) {
            if (!(entry instanceof Map<?, ?> semanticTable)) {
                continue;
            }
            Object alias = semanticTable.get("node_relation") instanceof Map<?, ?> relation ? relation.get("alias") : null;
            Object table = alias != null ? alias : semanticTable.get("name");
            if (table == null) {
                continue;
            }
            Set<String> columns = byTable.computeIfAbsent(table.toString().toLowerCase(Locale.ROOT),
                    k -> new LinkedHashSet<>());
            // 펴지 않고 나간 `*` 는 내려간 열도 낸다.
            for (Map<String, Object> column : ManifestColumns.withInactive(semanticTable)) {
                Object physical = column.get("column") != null ? column.get("column") : column.get("name");
                if (physical != null) {
                    columns.add(physical.toString());
                }
            }
        }
        return byTable;
    }

    /** 한 호출로 넷을 다 거는 짧은 길 — 사이에 할 일이 없는 표면용. */
    public Executable prepare(SemanticSqlRequest req) {
        Rewritten rewritten = rewrite(req);
        if (rewritten.rejected()) {
            return Executable.compileRejected(rewritten.rejectReason(), rewritten.rewrites(), rewritten.sql(),
                    List.of());
        }
        return toExecutable(rewritten, req);
    }

    /**
     * source 마다 조각으로 나눠 도는 문장처럼 이 관문을 통째로 지나지 않는 문장의 1차 분석 — 쓴 그대로 읽고,
     * {@link #rewrite} 의 1차 분석과 같은 자리에서 semantic 이름으로 접는다. {@code dialects} 를 차례로 대 보아 처음
     * 읽힌 방언으로 분석하고, 어느 방언으로도 읽지 못하면 null 이다.
     */
    public AnalyzeSqlResult authoredFirstPass(String sql, List<String> dialects, Long versionId, String userId) {
        // 조각마다 방언이 다를 수 있어 문장 전체를 한 방언으로 읽는 것은 시도일 뿐이다 — 읽히는 방언이 있을 때만 분석이 선다.
        SemanticLayerLoader loader = versionId != null
                ? new SemanticLayerLoader(userId, semanticService, versionId)
                : new SemanticLayerLoader(userId, semanticService);
        for (String dialect : dialects) {
            SqlAnalysisService analysis = sqlServiceFactory.createSqlAnalysis(dialect, loader);
            AnalyzeSqlResult firstPass = analysis.analyze(sql, false);
            if (firstPass != null && firstPass.isValid()) {
                return named(firstPass, analysis, null);
            }
        }
        return null;
    }

    // ===== 안쪽 =====

    // 소스 판정에만 쓰는 읽기다 — 이 분석기로 찍은 문장은 내보내지 않는다. 유도된 소스가 기본 소스와 다르면 그 소스의
    // 방언으로 처음부터 다시 풀고, 기본 소스로 떨어지면 기본 방언이 못 읽은 그대로 읽기 전용 판정이 거부한다.
    private Set<String> tablesReadInBoundDialects(String sql, Long versionId, String defaultDialect,
            SemanticSqlRequest req) {
        if (versionId == null) {
            return Set.of();
        }
        Long universeId = slVersionService.findVersionById(versionId).map(LayerVersion::getUniverseId).orElse(null);
        SemanticLayerLoader loader = null;
        for (String dialect : statementTargetResolver.boundDialects(universeId)) {
            if (dialect.equalsIgnoreCase(defaultDialect)) {
                continue;
            }
            try {
                loader = loader != null ? loader : newLoader(req, versionId);
                SqlAnalysisService analysis = sqlServiceFactory.createSqlAnalysis(dialect, loader);
                AnalyzeSqlResult read = analysis == null ? null : analysis.analyze(sql, false);
                if (read != null && read.isValid()) {
                    return tableRefsFrom(read);
                }
            } catch (RuntimeException e) {
                log.debug("[sl-route] {} 방언으로 참조 테이블을 읽지 못함 - ctx: {}, err: {}",
                        dialect, req.logCtx(), e.toString());
            }
        }
        return Set.of();
    }

    // 기본 방언이 테이블을 하나도 읽지 못했으면 Universe 가 묶은 소스들의 방언으로 다시 읽는다 — 조회의 그것과 같은 까닭이다.
    private Set<String> tablesWritten(String sql, Long versionId, String defaultDialect) {
        Set<String> tables = WriteBreakdown.extract(sql, defaultDialect).touchedTables();
        if (!tables.isEmpty() || versionId == null) {
            return tables;
        }
        Long universeId = slVersionService.findVersionById(versionId).map(LayerVersion::getUniverseId).orElse(null);
        for (String dialect : statementTargetResolver.boundDialects(universeId)) {
            if (dialect.equalsIgnoreCase(defaultDialect)) {
                continue;
            }
            Set<String> read = WriteBreakdown.extract(sql, dialect).touchedTables();
            if (!read.isEmpty()) {
                return read;
            }
        }
        return Set.of();
    }

    /** 한 번의 이름 해소 결과. */
    private record Pass(String sql, List<ExecutionRewrite> rewrites,
            List<SqlAnalysisService.AppliedRewrite> names,
            Map<String, String> selectAliasTrace, Map<String, String> maskingAliasTrace,
            Map<String, String> selectSourceTables,
            Set<String> tables, AnalyzeSqlResult firstPass, SelectAliasTrace.Concatenations concatenations,
            Map<String, List<String>> valueSources, Map<String, String> lineageAliasTrace) {
    }

    // 분석기가 문장을 읽지 못하면 쓴 그대로 간다 — 읽지 못한 문장에는 풀 이름이 없고, 읽기 전용 판정이 뒤에서 다시 읽는다.
    // SL 전개는 어느 호출자에게나 켠다 — 물리 이름은 자기 자신으로 풀려 물리 이름으로 쓴 gold 에게도 no-op 이다.
    // 함정: 그 멱등성은 한 semantic table 의 논리 이름이 다른 semantic table 의 물리 테이블 이름을 가리지 않는다는 규칙
    // 위에 선다(SemanticIdentityHelper#findTableNameShadowConflict 가 저작 시점에 막는다). 그 관문을 걷어내면 gold 에서
    // 전개를 끄는 길을 다시 열어야 한다.
    private Pass resolveNames(String sql, SqlAnalysisService analysis, SemanticSqlRequest req, Long sourceId) {
        AnalyzeSqlResult analyzed = analyzeOrNull(sql, analysis, req.logCtx(), sourceId);
        if (analyzed == null) {
            return new Pass(sql, List.of(), List.of(), Map.of(), Map.of(), Map.of(), Set.of(), null,
                    SelectAliasTrace.Concatenations.NONE, Map.of(), Map.of());
        }
        // 펴지 못한 EXPRESSION() 은 실행할 문장이 없다 — 거부는 호출자가 firstPass 에서 읽는다.
        String resolved = analyzed.getExpressionRejection() == null && analyzed.getRewrittenSql() != null
                && !analyzed.getRewrittenSql().isBlank() ? analyzed.getRewrittenSql() : sql;
        List<SqlAnalysisService.AppliedRewrite> names = analyzed.getAppliedRewrites();
        List<ExecutionRewrite> rewrites = new ArrayList<>();
        for (SqlAnalysisService.AppliedRewrite a : names) {
            if (a.from() != null && a.to() != null) {
                rewrites.add(ExecutionRewrite.sl(a.from(), a.to(), a.target()));
            }
        }
        return new Pass(resolved, rewrites, names, analyzed.getSelectAliasTrace(), analyzed.getMaskingAliasTrace(),
                analyzed.getSelectSourceTables(), tableRefsFrom(analyzed), analyzed,
                new SelectAliasTrace.Concatenations(analyzed.getSelectConcatenations(),
                        analyzed.getColumnEqualities(), analyzed.getCodeValueTrace(), analyzed.isSetOperation(),
                        analyzed.getChangedHeaders()),
                analyzed.getValueSources(), analyzed.getLineageAliasTrace());
    }

    // 문장 본문에는 조건값이 있어 길이만 남긴다 — 분석 실패의 메시지·오류 문구도 문장의 토큰을 되풀이한다.
    private static AnalyzeSqlResult analyzeOrNull(String sql, SqlAnalysisService analysis, String logCtx,
            Long sourceId) {
        if (analysis == null) {
            log.info("[sl-resolve/{}] SQL 분석기 미주입 — 쓴 그대로 진행", logCtx);
            return null;
        }
        int sqlChars = sql == null ? 0 : sql.length();
        AnalyzeSqlResult analyzed;
        try {
            analyzed = sourceId == null ? analysis.analyze(sql, true) : analysis.analyze(sql, true, sourceId);
        } catch (Exception e) {
            log.warn("[sl-resolve/{}] analyze_sql 호출 실패, 쓴 그대로 진행: {} (sqlChars={})",
                    logCtx, e.getClass().getSimpleName(), sqlChars);
            return null;
        }
        if (!analyzed.isValid()) {
            log.warn("[sl-resolve/{}] analyze_sql 실패, 쓴 그대로 진행: errors={} (sqlChars={})",
                    logCtx, analyzed.getErrors().size(), sqlChars);
            return null;
        }
        return analyzed;
    }

    /**
     * 판정하지 않는 경우: DB 브라우저(데이터베이스 전체를 읽는 화면이다), 셰이퍼가 없거나 manifest 를 읽지 못한 경우(Semantic Layer 가
     * 없는 구성 — manifest 를 못 읽은 배포는 셰이핑이 규칙이 있는 쪽으로 보고 거부한다), 그리고 그 Version 이 허용으로 둔 경우.
     */
    private SemanticSchemaGuard.Verdict judgeSemanticSchema(String sql, Rewritten rewritten, SemanticSqlRequest req) {
        if (req.browsesDatabase()) {
            return SemanticSchemaGuard.Verdict.pass(sql);
        }
        AccessShaper shaper = shaperOf(rewritten.target(), req);
        if (shaper == null) {
            return SemanticSchemaGuard.Verdict.pass(sql);
        }
        Map<String, Object> manifest;
        try {
            manifest = shaper.manifest();
        } catch (RuntimeException e) {
            log.warn("semantic schema 판정용 manifest 를 읽지 못함 — 판정 생략 - ctx: {}, err: {}", req.logCtx(),
                    e.getMessage());
            return SemanticSchemaGuard.Verdict.pass(sql);
        }
        // semantic table 목록 칸이 없는 것은 manifest 가 아니다(직렬화는 semantic table 이 없어도 빈 목록을 싣는다) — 판정할 semantic schema 가 없다.
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?>)) {
            return SemanticSchemaGuard.Verdict.pass(sql);
        }
        Long versionId = shaper.ruleVersionId() != null ? shaper.ruleVersionId() : resolveVersionId(req);
        if (versionSettingService != null && !versionSettingService.rejectsOutsideSemanticSchema(versionId)) {
            return SemanticSchemaGuard.Verdict.pass(sql);
        }
        String dialect = rewritten.target() != null && rewritten.target().dialect() != null
                ? rewritten.target().dialect() : dialectOf(req);
        if (dialect == null) {
            dialect = shaper.dialect();
        }
        if (dialect == null) {
            // 셰이퍼는 방언 없이 만들 수 없다 — 여기 오는 것은 흉내 낸 셰이퍼뿐이다.
            return SemanticSchemaGuard.Verdict.pass(sql);
        }
        Dialect at;
        try {
            at = Dialect.of(dialect);
        } catch (IllegalArgumentException e) {
            return new SemanticSchemaGuard.Verdict(sql, null, "The statement's SQL dialect is unknown, so it could"
                    + " not be checked against the semantic schema.");
        }
        DbSource target = rewritten.target() != null && rewritten.target().connection() != null
                ? rewritten.target().connection() : req.connection();
        return SemanticSchemaGuard.judge(sql, at, manifest, targetSourceIdOf(rewritten, req), defaultDatabaseOf(target),
                req.attributes(), relationshipsOf(target));
    }

    // 위임(PROXY)의 Database 칸은 접속에 쓰이지 않아 표시용 이름일 수 있다 — catalog 한정자로 쓰는 조합에서만 믿는다.
    private static String defaultDatabaseOf(DbSource target) {
        if (target == null) {
            return null;
        }
        return target.isProxy() ? target.resolveCatalogQualifier() : target.readCatalog();
    }

    /** 관계 경로를 따라갈 길 — 직결 Salesforce 만 객체 describe 로 읽는다. 위임(PROXY)은 읽을 길이 없다. */
    private SemanticSchemaGuard.Relationships relationshipsOf(DbSource target) {
        if (salesforceService == null || target == null || target.transport() != DbTransport.SALESFORCE) {
            return null;
        }
        return (object, relationship) -> {
            SalesforceService.SObjectField field = salesforceService.describe(target, object).relationship(relationship);
            return field == null ? null : new SemanticSchemaGuard.Relationship(field.name(), field.referenceTo());
        };
    }

    // 소스 판정이 짚은 binding, 없으면 호출자 연결의 binding. 못 정하면 null 이다.
    private Long targetSourceIdOf(Rewritten rewritten, SemanticSqlRequest req) {
        Long targetSourceId = rewritten.route() != null ? rewritten.route().universeSourceId() : null;
        if (targetSourceId == null && req.connection() != null && req.connection().getId() != null) {
            try {
                targetSourceId = universeResolver.bindingOf(req.connection().getId(), req.userId(), req.versionId());
            } catch (RuntimeException e) {
                targetSourceId = null;
            }
        }
        return targetSourceId;
    }

    /**
     * PROXY 연결에서만 감싼다 — 토큰과 복호화 목록을 받아 줄 상대가 게이트웨이뿐이라, JDBC·BigQuery 로
     * 토큰을 보내면 DB 가 문자열 그대로 비교해 예외 없이 0 건이 된다.
     */
    private EncWrapper.Result encWrap(String sql, Rewritten rewritten, SemanticSqlRequest req) {
        DbSource conn = connectionOf(rewritten.target(), req);
        AccessShaper shaper = shaperOf(rewritten.target(), req);
        if (conn == null || !conn.isProxy() || shaper == null) {
            return EncWrapper.Result.untouched(sql);
        }
        String dialect = rewritten.target() != null && rewritten.target().dialect() != null
                ? rewritten.target().dialect() : dialectOf(req);
        EncWrapper.Result result;
        try {
            // 키는 이 문장이 실행될 소스의 semantic table 것만 — 다른 소스에 같은 물리 이름의 semantic table 이 있어도 그쪽 키는 끼지 않는다.
            result = EncWrapper.wrap(sql, dialect, shaper.encryptionKeys(targetSourceIdOf(rewritten, req)));
        } catch (RuntimeException e) {
            // 셰이핑과 달리 원본 유지로 내려가지 않는다 — 암호화 컬럼이 등록된 배포라면 평문 조건이 그대로 나간다.
            log.warn("암호화 컬럼 처리 실패 - ctx: {}, err: {}", req.logCtx(), e.toString());
            return EncWrapper.Result.rejected(sql, EncWrapper.PROCESSING_FAILED_REASON);
        }
        for (EncWrapper.Applied site : result.appliedSites()) {
            // 값은 남기지 않는다 — 감싸려던 그 값이다.
            log.info("암호화 조건 감쌈 - ctx: {}, {}.{} key={} values={}",
                    req.logCtx(), site.table(), site.column(), site.encKey(), site.values());
        }
        if (!result.decryptColumns().isEmpty()) {
            log.info("복호화 요청 - ctx: {}, columns: {}", req.logCtx(), result.decryptColumns());
        }
        return result;
    }

    /**
     * 소스 판정이 호출자의 연결 밖을 짚었으면 그 소스의 방언으로 만든 셰이퍼가 이긴다 — 호출자의 셰이퍼는
     * 기본 연결의 문법이라, 이미 그 소스 문법으로 풀린 문장을 다시 찍으면 다른 문법으로 번역된다.
     */
    private static AccessShaper shaperOf(StatementTargetResolver.Target target, SemanticSqlRequest req) {
        AccessShaper derived = target == null ? null : target.accessShaper();
        if (derived != null && target.connection() != null && !sameConnection(req.connection(), target.connection())) {
            return derived;
        }
        return req.accessShaper() != null ? req.accessShaper() : derived;
    }

    private static DbSource connectionOf(StatementTargetResolver.Target target, SemanticSqlRequest req) {
        DbSource derived = target == null ? null : target.connection();
        return derived != null ? derived : req.connection();
    }

    private static boolean sameConnection(DbSource requested, DbSource derived) {
        return requested != null && requested.getId() != null && requested.getId().equals(derived.getId());
    }

    private AccessShaping shape(String sql, Rewritten rewritten, SemanticSqlRequest req) {
        AccessShaper shaper = shaperOf(rewritten.target(), req);
        DbSource conn = connectionOf(rewritten.target(), req);
        if (shaper == null && rewritten.target() != null && rewritten.target().shaperUnavailable()) {
            return accessShapingService.shaperUnavailable(sql, conn, req.option());
        }
        if (req.shapeTimeoutMs() <= 0) {
            return accessShapingService.shape(sql, shaper, conn, req.option(), req.logCtx(),
                    req.attributes(), req.userId());
        }
        // 상한을 두는 자리는 하나뿐이다(채점 배치) — 셰이핑 자체는 동기 계산이라 여기서만 감싼다.
        CompletableFuture<AccessShaping> pending = null;
        try {
            final AccessShaper bound = shaper;
            pending = Async.supplyAsync(
                    () -> accessShapingService.shape(sql, bound, conn, req.option(), req.logCtx(),
                            req.attributes(), req.userId()));
            return pending.get(req.shapeTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pending.cancel(true);
            log.warn("권한 셰이핑 중단 - ctx: {}", req.logCtx());
            return accessShapingService.abandoned(sql, shaper, conn, req.option());
        } catch (TimeoutException e) {
            // 이미 도는 셰이핑은 끊지 못하지만, 공용 풀 큐에서 아직 기다리는 것은 취소돼 실행되지 않는다 — 놓아두면
            // 풀이 붐빌수록 아무도 읽지 않을 셰이핑이 쌓여 뒤 문장의 상한을 다시 넘긴다.
            pending.cancel(true);
            log.warn("권한 셰이핑 시간 초과({}ms) - ctx: {}", req.shapeTimeoutMs(), req.logCtx());
            return accessShapingService.abandoned(sql, shaper, conn, req.option());
        } catch (ExecutionException e) {
            log.warn("권한 셰이핑 실패 - ctx: {}", req.logCtx(), e.getCause());
            return accessShapingService.abandoned(sql, shaper, conn, req.option());
        } catch (RuntimeException e) {
            log.warn("권한 셰이핑 실패 - ctx: {}", req.logCtx(), e);
            return accessShapingService.abandoned(sql, shaper, conn, req.option());
        }
    }

    /**
     * 이름 해소와 권한 셰이핑이 볼 Semantic Layer version. 호출자가 지목했으면 그것이고, 아니면 그
     * DbSource 가 속한 Universe 의 main 이다 — 저장물을 다시 실행하는 표면은 저작 시점이 아니라
     * <b>지금</b> 의 큐레이션으로 돌아야 한다.
     *
     * <p>그 Universe 에 active main 이 없으면 던진다 — null 을 돌려주면 역매핑이 "등록된 Code Mapping 없음" 으로
     * 읽어, 결과의 코드가 라벨 없이 나간다.
     */
    public Long resolveVersionId(SemanticSqlRequest req) {
        if (req.versionId() != null) {
            return req.versionId();
        }
        if (req.connection() == null || req.connection().getId() == null) {
            return null;
        }
        return mainVersionIdOf(universeResolver.resolve(req.connection().getId(), req.userId()));
    }

    /** 그 Universe 의 main. active main 이 없으면 {@link #resolveVersionId} 와 같은 이유로 던진다. */
    public Long mainVersionIdOf(Long universeId) {
        return slVersionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId)
                .orElseThrow(() -> {
                    // 일시적 실패가 아니라 거절이다 — 보고서 갱신은 그 타입으로 둘을 가른다. 일반 예외로 던지면 갱신이 옛 스냅샷을
                    // 지키고 사유를 숨겨, 깨진 배포가 멀쩡한 결과 뒤에 숨는다. 사유는 Physical SQL 이 같은 경우에 내는 것과 같다.
                    log.warn("active main 없음 — 거부 - universeId: {}", universeId);
                    return new RefusedBeforeExecutionException(ExceptionMessage.NOT_FOUND,
                            AccessShapingService.NO_ACTIVE_MAIN_REASON);
                });
    }

    /**
     * 문장이 semantic table 을 하나도 안 짚었을 때 쓰는 좌표. 호출자가 든 client 가 있으면 그것을 쓰고,
     * 없으면 이 연결의 방언으로 만든다. 유도된 소스의 좌표({@link StatementTargetResolver})와 같은 loader 를 쓴다 —
     * 물리 이름으로 쓴 문장은 이름 해소가 직접 받으므로 manifest 에 물리 이름을 얹지 않는다.
     */
    private StatementTargetResolver.Target fallbackTarget(SemanticSqlRequest req, Long versionId) {
        DbSource conn = req.connection();
        String dialect = dialectOf(req);
        SqlAnalysisService analysis = req.analysis();
        AccessShaper shaper = req.accessShaper();
        boolean shaperUnavailable = false;
        // 분석기와 셰이퍼가 loader 하나를 나눠 든다 — 따로 들면 문장 하나에 manifest 를 두 번 파싱한다.
        SemanticLayerLoader loader = analysis == null ? null : reusableLoader(analysis, versionId);
        if (dialect != null && analysis == null) {
            loader = newLoader(req, versionId);
            try {
                analysis = sqlServiceFactory.createSqlAnalysis(dialect, loader);
            } catch (Exception e) {
                // 분석기를 못 만들면 이름 해소 같은 후처리가 no-op 으로 내려간다 — Semantic Layer 가 없는 배포에서
                // 실행 자체가 죽지 않게 하는 쪽이다.
                log.warn("SL 분석기 생성 실패 (후처리 미적용) - ctx: {}, err: {}", req.logCtx(), e.getMessage());
            }
        }
        if (dialect != null && shaper == null) {
            try {
                shaper = sqlServiceFactory.createAccessShaper(
                        dialect, loader != null ? loader : newLoader(req, versionId));
            } catch (Exception e) {
                // 분석기와 달리 no-op 으로 내려가지 않는다 — Version 이 있으면 규칙이 있을 수 있고, 규칙이 있는지
                // 모르는 채 원본을 내보내는 것이 곧 권한 없는 실행이다. Version 이 없는 구성만 걸 규칙이 없다.
                shaperUnavailable = versionId != null;
                log.warn("Access Rule 셰이퍼 생성 실패 ({}) - ctx: {}",
                        shaperUnavailable ? "거부" : "셰이핑 미적용", req.logCtx(), e);
            }
        }
        return new StatementTargetResolver.Target(conn, shaper, dialect, analysis, shaperUnavailable);
    }

    private SemanticLayerLoader newLoader(SemanticSqlRequest req, Long versionId) {
        return versionId != null
                ? new SemanticLayerLoader(req.userId(), semanticService, versionId)
                : new SemanticLayerLoader(req.userId(), semanticService);
    }

    /**
     * 호출자가 든 분석기의 loader 를 셰이퍼가 이어 받아도 되는가. 같은 Version 을 지목한 loader 만이다 — Version 없는
     * loader 는 그 loader 를 만든 사람의 main 을 읽어, 이 요청의 셰이퍼가 다른 규칙을 볼 수 있다.
     */
    private static SemanticLayerLoader reusableLoader(SqlAnalysisService analysis, Long versionId) {
        SemanticLayerLoader loader = analysis.semanticLayerLoader();
        return loader != null && versionId != null && versionId.equals(loader.versionId()) ? loader : null;
    }

    /**
     * 이 문장을 찍을 방언. 호출자가 아는 것이 우선이다 — 연결이 방언을 못 내는 부분 구성에서도
     * 호출자가 자기 client 로 이미 정해 둔 방언이 있으면 그것이 참이다.
     */
    private static String dialectOf(SemanticSqlRequest req) {
        if (req.dialect() != null && !req.dialect().isBlank()) {
            return req.dialect();
        }
        if (req.connection() == null) {
            return null;
        }
        try {
            return req.connection().resolveDialect();
        } catch (Exception e) {
            return null;
        }
    }

    // pinAsked — 소스 판정이 같은 이름의 테이블을 가르려고 호출자가 묶인 소스를 물었으면 선다.
    private SqlSourceRouter.Route routeOf(Long versionId, Set<String> tables, SemanticSqlRequest req,
            AtomicBoolean pinAsked) {
        if (versionId == null || tables.isEmpty()) {
            return emptyRoute();
        }
        // 소스를 따라가는 호출자의 연결은 지목이 아니라 기본값이라, 같은 이름의 테이블을 가르는 근거가 못 된다.
        Supplier<Long> pinned = req.followsSource() || req.connection() == null
                ? () -> null
                : () -> {
                    pinAsked.set(true);
                    return universeResolver.bindingOf(req.connection().getId(), req.userId(), versionId);
                };
        return sqlSourceRouter.route(versionId, tables, pinned);
    }

    /** 유도된 좌표가 호출자의 연결 밖인데 호출자가 그리로 옮겨 갈 수 없는가. */
    private static boolean movedAway(SemanticSqlRequest req, StatementTargetResolver.Target target) {
        if (req.followsSource() || target == null || target.connection() == null
                || req.connection() == null) {
            return false;
        }
        Long from = req.connection().getId();
        Long to = target.connection().getId();
        return from != null && to != null && !from.equals(to);
    }

    private static ExpressionRejection expressionRejectionOf(Pass pass) {
        return pass.firstPass() == null ? null : pass.firstPass().getExpressionRejection();
    }

    // 1 차 분석을 실어 보낸다 — 표면이 거부 까닭(code)을 거기서 읽는다.
    private static Rewritten expressionRejected(Pass pass, SqlAnalysisService analysis,
            StatementTargetResolver.Target target) {
        return new Rewritten(null, expressionRejectionOf(pass).message(), List.of(), List.of(),
                Map.of(), Map.of(), Set.of(), named(pass.firstPass(), analysis, null), emptyRoute(), target);
    }

    // 1차 분석의 참조·절별 분해를 semantic 이름으로 접는 곳은 여기 하나다 — agent 가 physical 이름으로 써도
    // 대화·조회·Data Endpoint 가 같은 이름을 보고, 표면마다 접기를 잊을 자리가 없다. 이름 해소가 읽은 그 manifest 로
    // 접는다. 표시·근거용 파생이라 manifest 를 못 읽으면 쓴 이름 그대로 둔다.
    private static AnalyzeSqlResult named(AnalyzeSqlResult firstPass, SqlAnalysisService analysis, Long sourceId) {
        SemanticLayerLoader loader = analysis == null ? null : analysis.semanticLayerLoader();
        if (firstPass == null || loader == null) {
            return firstPass;
        }
        try {
            SemanticNames names = SemanticNames.of(loader.loadSemanticLayer());
            if (names.isEmpty()) {
                return firstPass;
            }
            SqlReferences.References references =
                    FirstPassNames.references(firstPass.getReferences(), names, sourceId);
            JsonNode breakdown = FirstPassNames.breakdown(firstPass.getClauseBreakdownWithSourceSchema(), names,
                    sourceId, references == null ? null : references.tables());
            return firstPass.withNames(references, breakdown);
        } catch (RuntimeException e) {
            log.warn("1차 분석 이름 접기 실패 (쓴 이름 그대로) - {}", e.toString());
            return firstPass;
        }
    }

    private static Rewritten rejected(String reason, SqlSourceRouter.Route route,
            StatementTargetResolver.Target target) {
        return new Rewritten(null, reason, List.of(), List.of(), Map.of(), Map.of(),
                Set.of(), null, route, target);
    }

    private boolean deniesTable(String sql, StatementTargetResolver.Target target, SemanticSqlRequest req) {
        return accessShapingService.tableDenial(sql, shaperOf(target, req), connectionOf(target, req),
                req.option(), req.logCtx(), req.attributes(), req.userId()).isPresent();
    }

    // route 는 비운다 — 거부 문구가 아니어도 route 가 실은 semantic table 이름이 응답으로 나가는 길을 열어 두지 않는다.
    // 이름 해소가 거부한 1차 분석도 비운다 — 표면은 그 거부 까닭(후보 이름을 싣는다)을 테이블 거부보다 먼저 읽는다.
    private static Rewritten tableDeniedAhead(Pass pass, List<ExecutionRewrite> formattedRewrites,
            StatementTargetResolver.Target target) {
        List<ExecutionRewrite> rewrites = new ArrayList<>(formattedRewrites);
        rewrites.addAll(pass.rewrites());
        return new Rewritten(pass.sql(), null, rewrites, pass.names(),
                pass.selectAliasTrace(), pass.maskingAliasTrace(), pass.selectSourceTables(), pass.tables(),
                expressionRejectionOf(pass) == null ? pass.firstPass() : null, emptyRoute(), target,
                pass.concatenations(), pass.valueSources(), pass.lineageAliasTrace(), true);
    }

    private static SqlSourceRouter.Route emptyRoute() {
        return new SqlSourceRouter.Route(null, List.of(), null);
    }

    private static Set<String> tableRefsFrom(AnalyzeSqlResult result) {
        if (result == null || result.getReferences() == null) {
            return Set.of();
        }
        return new LinkedHashSet<>(result.getReferences().tables());
    }

    private static String reasonOr(String reason, String fallback) {
        return (reason != null && !reason.isBlank()) ? reason : fallback;
    }
}

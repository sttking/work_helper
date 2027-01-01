package com.daquv.quvi.service.federation.federationsql;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RefusedBeforeExecutionException;
import com.daquv.quvi.exception.StatementRefusedException;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationQueryExecutor.FederationException;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.SubstrateFunctions;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.CodeMappingKeyResolver;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.util.Async;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

/**
 * source 를 걸치는 문장 하나를 조각별로 실행해 조합한다 — agent 가 추출·조립으로 하는 일을 문장 한 개에서 한다.
 * Gold·수집 쿼리·저장된 문장(보고서·Data Endpoint)·질의 agent 밖의 ExecuteSql 이 같은 나누기 판정을 쓴다.
 *
 * <p>조각 하나는 호출자가 준 {@link FragmentGate} 를 지나 자기 source 의 방언 그대로 나가고, 조합 문장은 시스템이
 * 고치지 않는다. 문장을 어떤 관문에 태울지(Semantic Layer 전개·권한 셰이핑 또는 물리 문장)는 호출자의 몫이다 —
 * 여기는 어디로 나눌지와 어디서 합칠지만 안다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FederationSqlRunner {

    // 주석·문자열 안의 일치도 잡는다 — 거친 문지기일 뿐이고, 나눌지는 분리기가 정한다.
    private static final Pattern SUBQUERY_OPEN = Pattern.compile("\\(\\s*(select|with)\\b", Pattern.CASE_INSENSITIVE);

    private final FederationQueryExecutor federation;
    private final FederationSubstrate substrate;
    private final SqlSourceRouter sourceRouter;
    private final UniverseService universeService;
    private final ReverseCodeMappingApplier reverseCodeMappingApplier;
    private final SemanticSqlGateway gateway;

    /**
     * @param sourceOf 조각 이름 → 그 조각이 도는 source 좌표
     * @param sql      나누기 전 작성자가 쓴 문장 — 절별 분해의 원천. null 이면 분해하지 않는다
     */
    public record Prepared(StatementSplitter.Plan plan, Map<String, Long> sourceOf, String sql) {

        public Prepared(StatementSplitter.Plan plan, Map<String, Long> sourceOf) {
            this(plan, sourceOf, null);
        }
    }

    /**
     * 관문을 지난 조각 하나.
     *
     * @param runOn         이 조각이 실제로 나갈 연결. 관문이 소스를 옮겼으면 {@code start} 와 다르다
     * @param semanticTableName     계보의 근거가 될 semantic table 이름. {@code null} 이면 조각이 읽는 첫 semantic table
     * @param semanticTableByTable  {@link LoadLineageRegistry#semanticTableByTable} 의 값. 조각이 semantic table 을 여럿 짚었을 때 계보의
     *                      소속을 컬럼마다 정한다. {@code null} 이면 모든 컬럼이 {@code semanticTableName} 소속이다
     * @param lineageAliasTrace 아래 셋은 적재 컬럼의 계보 재료다. 물리 문장은 비운다
     * @param maskingAliasTrace 조각 문장의 Masking 되짚기와 정책명 재료 — 적재에 Masking 재료로 남아, 조합 결과의 Masking 이
     *                      조각을 거슬러 원본 컬럼을 짚고 조각 문장까지 민감 컬럼에 닿았는지에 센다. {@code null} 이면 이 조각의
     *                      컬럼은 모두 되짚지 못한 것으로 남는다(문장이 민감 컬럼에 닿았으면 통째로 가려진다)
     */
    public record Gated(ExecutableSql sql, DbSource runOn, String semanticTableName, Map<String, String> semanticTableByTable,
                        Map<String, String> lineageAliasTrace, Map<String, String> selectSourceTables,
                        SelectAliasTrace.Concatenations concatenations,
                        List<ExecutionRewrite> rewrites, boolean touchedSensitive,
                        Map<String, String> maskingAliasTrace, Map<String, List<String>> valueSources) {

        public Gated(ExecutableSql sql, DbSource runOn, String semanticTableName, Map<String, String> semanticTableByTable,
                     Map<String, String> lineageAliasTrace, Map<String, String> selectSourceTables,
                     SelectAliasTrace.Concatenations concatenations, List<ExecutionRewrite> rewrites,
                     boolean touchedSensitive) {
            this(sql, runOn, semanticTableName, semanticTableByTable, lineageAliasTrace, selectSourceTables,
                    concatenations, rewrites, touchedSensitive, null, null);
        }

        public Gated {
            lineageAliasTrace = lineageAliasTrace == null ? Map.of() : lineageAliasTrace;
            selectSourceTables = selectSourceTables == null ? Map.of() : selectSourceTables;
            concatenations = concatenations == null ? SelectAliasTrace.Concatenations.NONE : concatenations;
            rewrites = rewrites == null ? List.of() : rewrites;
        }

        /** 계보 없는 물리 문장. */
        public static Gated physical(ExecutableSql sql, DbSource runOn) {
            return new Gated(sql, runOn, null, null, null, null, null, List.of(), false);
        }
    }

    /** 관문이 조각을 거부했다 — 사유가 그대로 작성자에게 간다. */
    public static final class Refused extends RuntimeException {
        public Refused(String reason) {
            super(reason);
        }

        /** @param cause 관문이 던진 것 — {@link RefusedBeforeExecutionException} 이면 조각 이름을 붙여도 실행 전 거절로 남는다 */
        public Refused(String reason, Throwable cause) {
            super(reason, cause);
        }
    }

    /** 조각 SQL 과 그 source 의 연결로 실행문을 만든다. 거부면 {@link Refused} 를 던진다. */
    @FunctionalInterface
    public interface FragmentGate {
        Gated gate(String fragmentSql, DbSource start);
    }

    /**
     * @param mappedColumns 역매핑으로 라벨이 덮인 컬럼 — 헤더 타입을 되돌려 쓰는 호출자의 몫
     * @param touchedSensitive 조각 어느 하나라도 민감 컬럼에 닿았는가
     */
    public record Run(SqlResult result, Set<Integer> mappedColumns, List<ExecutionRewrite> rewrites,
                      boolean touchedSensitive, String assemblySql) {
    }

    /**
     * @return source 가 둘 이상으로 갈렸거나 조합 문장이 substrate 함수를 부를 때만 값이 있다 — 아니면 단일 source 경로 몫이다.
     *         {@code WITH} 로 시작하지도 괄호 서브쿼리를 품지도 않은 문장은 semantic table 이름 조회도 하지 않고 바로
     *         비어서 돌아온다
     * @throws IllegalArgumentException 나눌 모양이 아닐 때
     */
    public Optional<Prepared> prepare(String sql, Long versionId) {
        if (!mightBeFederationSql(sql)) {
            return Optional.empty();
        }
        Optional<StatementSplitter.Plan> split = StatementSplitter.split(sql,
                sourceRouter.reservedNames(versionId), semanticTables -> !sourceRouter.route(versionId, semanticTables).rejected());
        if (split.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Long> sourceOf = new LinkedHashMap<>();
        Set<Long> sources = new LinkedHashSet<>();
        for (StatementSplitter.Fragment f : split.get().fragments()) {
            SqlSourceRouter.Route route = sourceRouter.route(versionId, f.semanticTables());
            if (route.rejected()) {
                throw new IllegalArgumentException(piece(f) + " 안에서 서로 다른 source 의 table 을 함께 읽습니다."
                        + " source 마다 CTE 나 서브쿼리를 나누세요.");
            }
            if (!route.resolved()) {
                throw new IllegalArgumentException(piece(f) + " 이(가) 읽는 table 의 source 를 정할 수 없습니다.");
            }
            sourceOf.put(f.name(), route.universeSourceId());
            sources.add(route.universeSourceId());
        }
        // 생김새로만 가른다(조각 이름은 보지 않는다): source 가 하나여도 조합 문장이 substrate 함수를 부르면 그 문장은 고객 DB 에서
        // 돌 수 없다 — 분석을 위해 한 source 를 적재한 답이 이 꼴이다.
        boolean divide = sources.size() >= 2 || SubstrateFunctions.calledIn(split.get().assemblySql());
        return divide ? Optional.of(new Prepared(split.get(), sourceOf, sql)) : Optional.empty();
    }

    /**
     * 조각마다 {@code rewrite} 를 지나게 다시 쓴 문장 — 조각이 아닌 자리는 그대로다. 나눠 돌 문장이 아니면 비어 있다.
     * 조각은 제 source 의 방언으로 쓴 글이라, 문장 전체를 한 방언으로 읽는 처리가 못 하는 일을 조각 단위로 한다.
     *
     * @param rewrite (조각 문장, 그 조각이 도는 source 의 방언) → 고친 조각 문장
     * @throws IllegalArgumentException 나눌 모양이 아닐 때
     */
    public Optional<String> rewriteFragments(String sql, Long versionId, BiFunction<String, String, String> rewrite) {
        Optional<Prepared> prepared = prepare(sql, versionId);
        if (prepared.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        for (StatementSplitter.Fragment f : prepared.get().plan().fragments()) {
            // 조각은 원문의 글자 그대로이고 원문 순서로 나온다 — 앞 조각 뒤에서 찾는다.
            int at = sql.indexOf(f.sql(), cursor);
            if (at < 0) {
                return Optional.empty();
            }
            DbSource start = universeService.dbConnectionForBinding(prepared.get().sourceOf().get(f.name()))
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                            piece(f) + " 의 DB Source 를 찾을 수 없습니다."));
            String dialect = start.getDbType() == null ? null : start.resolveDialect();
            out.append(sql, cursor, at).append(rewrite.apply(f.sql(), dialect));
            cursor = at + f.sql().length();
        }
        return Optional.of(out.append(sql, cursor, sql.length()).toString());
    }

    /** 나눌 범위(CTE·괄호 서브쿼리)가 있을 수 있는 문장인가 — 글자만 본다. false 면 {@link #prepare} 는 비어서 돌아온다. */
    public static boolean mightBeFederationSql(String sql) {
        return sql != null && (sql.stripLeading().regionMatches(true, 0, "with", 0, 4)
                || SUBQUERY_OPEN.matcher(sql).find());
    }

    /**
     * 나눠 돈 문장이 민감 컬럼에 닿았는지 Masking 이 읽을 본문 — 조각마다 실제로 나간 문장들과 조합 문장. 이 문장을 돌린
     * 모든 경로가 이것으로 판정한다. null 인 자리는 건너뛴다.
     */
    public static String maskingScanText(List<String> fragmentSql, String assemblySql) {
        // 조합 문장은 적재 이름만 짚어, 그것만 보면 조각이 읽은 민감 컬럼을 놓친다. 계보의 reach 로는 대신하지 못한다 —
        // 조합 문장의 분석이 실패하면 reach 도 함께 비어, 되짚지 못한 컬럼을 평문으로 둔다.
        StringBuilder text = new StringBuilder();
        if (fragmentSql != null) {
            text.append(String.join(SensitiveMasker.STATEMENT_BREAK, fragmentSql));
        }
        if (assemblySql != null) {
            text.append(SensitiveMasker.STATEMENT_BREAK).append(assemblySql);
        }
        return text.toString();
    }

    /**
     * 계약: 적재는 호출마다 새 범위에 놓이고 끝나면 걷힌다({@link #runStreaming} 과 같다) — {@code workflowId} 가
     * 들고 있는 적재를 건드리지 않는다.
     *
     * @param subject      실패 문구에 쓰는 문장의 이름("Gold"·"수집 쿼리")
     * @param labelCodes   조합 결과에 Code Mapping 역매핑을 거는가 — 사람이 읽는 결과(Gold)만 건다.
     *                     코드값 자체를 긁는 수집은 걸지 않는다
     */
    public Run run(Prepared prepared, Long versionId, String userId, String workflowId, String subject,
            FragmentGate gate, boolean labelCodes) {
        checkAssembly(userId, subject, prepared.plan().assemblySql());
        String scope = workflowId + "#federation-sql-" + UUID.randomUUID();
        try {
            Loaded loaded = loadFragments(prepared, startsOf(prepared), userId, scope, subject, gate);
            String assemblySql = prepared.plan().assemblySql();
            SqlResult assembled = federation.assemble(scope, assemblySql);
            Set<Integer> mapped = Set.of();
            if (labelCodes && assembled != null && !assembled.isEmpty()) {
                Lineage lineage = lineageOf(assemblySql, userId, scope);
                mapped = reverseCodeMappingApplier.apply(userId, versionId, new ReverseCodeMappingApplier.Evidence(
                        lineage.codes().aliasTrace(), lineage.codes().concatenations(), lineage.hop()), assembled);
            }
            return new Run(assembled, mapped, loaded.rewrites(), loaded.touchedSensitive(), assemblySql);
        } catch (FederationException e) {
            throw failureOf(subject, e);
        } finally {
            // 적재는 문장 한 번의 수명이다 — 결과는 이미 힙에 있으므로 여기서 걷어도 비교에 영향이 없다.
            substrate.close(scope);
        }
    }

    /**
     * 조합 결과를 힙에 모으지 않고 {@code sink} 로 흘린다 — 사람이 보는 결과라 Code Mapping 역매핑을 batch 마다 건다.
     *
     * <p>계약: 적재는 호출마다 새 범위에 놓이고 끝나면 걷힌다. {@code workflowId} 는 실행 기록에만 쓰인다 — 그 workflow 가
     * 들고 있는 적재(대화 turn 의 추출)를 건드리지 않는다. 라벨이 덮인 컬럼의 VARCHAR 정정은 흐름이 끝나야 알 수 있어
     * {@link Streamed#columns()} 에 실린다.
     */
    public Streamed runStreaming(Prepared prepared, Long versionId, String userId, String workflowId, String subject,
            FragmentGate gate, SqlExecutor.RowBatchHandler sink) {
        checkAssembly(userId, subject, prepared.plan().assemblySql());
        String scope = workflowId + "#federation-sql-" + UUID.randomUUID();
        Map<String, DbSource> starts = startsOf(prepared);
        CompletableFuture<AnalyzeSqlResult> firstPass = startAuthoredFirstPass(prepared, versionId, userId, starts);
        try {
            Loaded loaded = loadFragments(prepared, starts, userId, scope, subject, gate);
            String assemblySql = prepared.plan().assemblySql();
            Lineage lineage = lineageOf(assemblySql, userId, scope);
            ReverseCodeMappingApplier.BatchMapper mapper = reverseCodeMappingApplier.newBatchMapper(userId, versionId,
                    new ReverseCodeMappingApplier.Evidence(
                            lineage.codes().aliasTrace(), lineage.codes().concatenations(), lineage.hop()));
            Labeling labeling = new Labeling(sink, mapper);
            federation.assembleStreaming(scope, assemblySql, labeling);
            AnalyzeSqlResult authored = awaitFirstPass(firstPass);
            return new Streamed(labeling.columns(), lineage.maskingJudged().aliasTrace(), loaded.executedSql(),
                    assemblySql, loaded.rewrites(), loaded.touchedSensitive(),
                    authored == null ? null : authored.getClauseBreakdown());
        } catch (FederationException e) {
            throw failureOf(subject, e);
        } finally {
            firstPass.cancel(true);
            substrate.close(scope);
        }
    }

    /**
     * @param columns        라벨이 덮인 컬럼을 VARCHAR 로 정정한 헤더
     * @param maskingTrace   결과 헤더 → 원본 물리 컬럼. 조각의 Masking 되짚기로 잇고, 끊긴 헤더는 빈 문자열이다 — Masking 판정의 재료
     * @param fragmentSql    조각마다 실제로 나간 문장. 민감 컬럼에 닿았는지는 이것과 조합 문장을 함께 본다
     * @param touchedSensitive 관문이 판정한 것 — 조각 어느 하나라도 민감 컬럼에 닿았는가
     * @param breakdown      나누기 전 작성자가 쓴 문장의 절별 분해 — semantic 이름으로 접혀 있다. 분해하지 못했으면 null
     */
    public record Streamed(List<ColumnHeader> columns, Map<String, String> maskingTrace, List<String> fragmentSql,
                           String assemblySql, List<ExecutionRewrite> rewrites, boolean touchedSensitive,
                           JsonNode breakdown) {

        public Streamed(List<ColumnHeader> columns, Map<String, String> maskingTrace, List<String> fragmentSql,
                        String assemblySql, List<ExecutionRewrite> rewrites, boolean touchedSensitive) {
            this(columns, maskingTrace, fragmentSql, assemblySql, rewrites, touchedSensitive, null);
        }
    }

    // 조합 문장은 분해하지 않는다 — 적재표 이름을 읽고, 나누기가 조각으로 옮긴 조건이 거기엔 없어 partial 표시만 남는다.
    // 쓴 문장 전체를 읽어야 조각 안의 조건도 분해에 자리를 얻는다. 바깥 문장은 substrate 방언이고 조각은 제 source 의
    // 방언이라, 읽히는 방언을 source 쪽부터 대 본다. 표시용 파생이라 실패가 결과를 막지 않는다.
    // 실행은 쓴 문장 전체를 분석하지 않아 이 분석은 덧붙는 한 번이다 — 조각 추출과 나란히 돌려, 행이 다 흐른 뒤에 줄 서지 않게 한다.
    private CompletableFuture<AnalyzeSqlResult> startAuthoredFirstPass(Prepared prepared, Long versionId, String userId,
            Map<String, DbSource> starts) {
        if (prepared.sql() == null) {
            return CompletableFuture.completedFuture(null);
        }
        List<String> dialects = new ArrayList<>();
        for (DbSource start : starts.values()) {
            String dialect = start.getDbType() == null ? null : start.resolveDialect();
            if (dialect != null && !dialects.contains(dialect)) {
                dialects.add(dialect);
            }
        }
        dialects.remove(DbType.DUCKDB.toDialect());
        dialects.add(DbType.DUCKDB.toDialect());
        // trap: 공용 풀 워커에서 같은 풀에 내고 기다리면, 풀이 그런 대기로 다 찼을 때 분해가 돌 스레드가 없어 멈춘다
        if (Async.onSharedPoolThread()) {
            return CompletableFuture.completedFuture(authoredFirstPass(prepared.sql(), dialects, versionId, userId));
        }
        try {
            return Async.supplyAsync(() -> authoredFirstPass(prepared.sql(), dialects, versionId, userId));
        } catch (RejectedExecutionException e) {
            // 공용 풀이 가득 차면 맡기는 자리에서 던져진다 — 여기서 도는 대신 버린다: 붐비는 때에 추출이 분해를 기다리게 된다
            log.warn("[federation-sql] 쓴 문장의 절별 분해를 공용 풀이 받지 않음 — 분해 없이 낸다: {}", e.toString());
            return CompletableFuture.completedFuture(null);
        }
    }

    private AnalyzeSqlResult authoredFirstPass(String sql, List<String> dialects, Long versionId, String userId) {
        try {
            return gateway.authoredFirstPass(sql, dialects, versionId, userId);
        } catch (RuntimeException e) {
            log.warn("[federation-sql] 쓴 문장의 절별 분해 실패 — 분해 없이 낸다: {}", e.toString());
            return null;
        }
    }

    private static AnalyzeSqlResult awaitFirstPass(CompletableFuture<AnalyzeSqlResult> firstPass) {
        try {
            return firstPass.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException | RuntimeException e) {
            log.warn("[federation-sql] 쓴 문장의 절별 분해 실패 — 분해 없이 낸다: {}", e.toString());
            return null;
        }
    }

    /** 조합 결과를 받을 sink 를 연다 — 적재와 계보가 선 뒤, 조합 문장이 흐르기 직전에 한 번 불린다. */
    @FunctionalInterface
    public interface SinkOpener {
        SqlExecutor.RowBatchHandler open(Lineage lineage, String assemblySql, List<String> fragmentSql);
    }

    /**
     * @param fragmentSql 조각마다 실제로 나간 문장
     * @param breakdown   {@link Streamed#breakdown()} 과 같다
     * @param features    같은 1차 분석의 구조 신호({@code has_cte} 등). 분해하지 못했으면 null
     */
    public record Ran(List<String> fragmentSql, String assemblySql, Lineage lineage, List<ExecutionRewrite> rewrites,
                      boolean touchedSensitive, JsonNode breakdown, Map<String, Boolean> features) {

        public Ran(List<String> fragmentSql, String assemblySql, Lineage lineage, List<ExecutionRewrite> rewrites,
                   boolean touchedSensitive) {
            this(fragmentSql, assemblySql, lineage, rewrites, touchedSensitive, null, null);
        }
    }

    /** 조각 하나의 적재가 한도를 넘어 보관되지 못했다 — 사유가 그대로 작성자에게 간다. */
    public static final class SliceRefused extends BusinessException {
        public SliceRefused(String message) {
            super(ExceptionMessage.INVALID_INPUT, message);
        }
    }

    /** 조합 문장이 읽기 전용·단일 문장 판정을 지나지 못했다 — 어느 조각도 추출하기 전이다. 사유가 그대로 작성자에게 간다. */
    public static final class AssemblyCompileFailed extends BusinessException {
        public AssemblyCompileFailed(String message) {
            super(ExceptionMessage.INVALID_INPUT, message);
        }
    }

    /**
     * 조합 문장이 substrate 에서 돌다 끊겼다 — 서버 사건({@code INTERNAL_ERROR})으로 올라간다. 조합 문장을 agent 가 쓴
     * 호출자는 이것을 잡아 {@link #failure()} 의 원문을 고칠 입력으로 돌려준다.
     */
    public static final class AssemblyFailed extends BusinessException {
        public AssemblyFailed(String detail, FederationException failure) {
            super(ExceptionMessage.INTERNAL_ERROR, detail, failure);
        }

        public FederationException failure() {
            return (FederationException) getCause();
        }
    }

    /**
     * 조각의 추출을 DB 가 거절했다 — 문구에 DB 오류 원문이 실린다. {@link #failure()} 는 원문을 낼 수 없는 호출자가 거절의
     * 종류를 가르는 재료다. cause 로 잇지 않는다: 이으면 사슬을 읽는 자리가 이 거절을 DB 오류로 다시 가른다.
     */
    public static final class ExtractionRefused extends BusinessException {
        private final transient FederationException failure;

        public ExtractionRefused(String detail, FederationException failure) {
            super(ExceptionMessage.INVALID_INPUT, detail);
            this.failure = failure;
        }

        public FederationException failure() {
            return failure;
        }
    }

    /**
     * 조합 결과를 호출자가 연 {@code opener} 의 sink 로 흘린다 — 계보로 가릴 자리·역매핑을 호출자가 정할 때 쓴다.
     *
     * <p>계약: 적재는 호출마다 새 범위에 놓이고 끝나면 걷힌다({@link #runStreaming} 과 같다). 추출·조합의 실패는
     * {@link FederationException} 그대로 올라가고, 역매핑은 걸지 않는다 — sink 가 거는 몫이다. 조합 문장이 읽기 전용 판정을
     * 지나지 못하면 {@link AssemblyCompileFailed}, 조각이 한도를 넘으면
     * {@link SliceRefused}, 값 하나를 쓰는 자리의 조각이 여러 행이면
     * {@link StatementRefusedException}, 관문이 거부하면 {@code gate} 가 던진 것이 그대로 올라간다.
     */
    public Ran runInto(Prepared prepared, Long versionId, String userId, String workflowId, String subject,
            FragmentGate gate, SinkOpener opener) {
        checkAssembly(userId, subject, prepared.plan().assemblySql());
        String scope = workflowId + "#federation-sql-" + UUID.randomUUID();
        Map<String, DbSource> starts = startsOf(prepared);
        CompletableFuture<AnalyzeSqlResult> firstPass = startAuthoredFirstPass(prepared, versionId, userId, starts);
        try {
            Loaded loaded = loadFragments(prepared, starts, userId, scope, subject, gate);
            String assemblySql = prepared.plan().assemblySql();
            Lineage lineage = lineageOf(assemblySql, userId, scope);
            federation.assembleStreaming(scope, assemblySql, opener.open(lineage, assemblySql, loaded.executedSql()));
            AnalyzeSqlResult authored = awaitFirstPass(firstPass);
            return new Ran(loaded.executedSql(), assemblySql, lineage, loaded.rewrites(), loaded.touchedSensitive(),
                    authored == null ? null : authored.getClauseBreakdown(),
                    authored == null ? null : authored.getFeatures());
        } finally {
            firstPass.cancel(true);
            substrate.close(scope);
        }
    }

    private record Loaded(List<ExecutionRewrite> rewrites, boolean touchedSensitive, List<String> executedSql) {
    }

    /** @return 조각 이름 → 그 조각이 처음 향하는 연결, 조각 순서대로 */
    private Map<String, DbSource> startsOf(Prepared prepared) {
        Map<String, DbSource> starts = new LinkedHashMap<>();
        for (StatementSplitter.Fragment f : prepared.plan().fragments()) {
            starts.put(f.name(), universeService.dbConnectionForBinding(prepared.sourceOf().get(f.name()))
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                            piece(f) + " 의 DB Source 를 찾을 수 없습니다.")));
        }
        return starts;
    }

    private Loaded loadFragments(Prepared prepared, Map<String, DbSource> starts, String userId, String scope,
            String subject, FragmentGate gate) {
        List<ExecutionRewrite> rewrites = new ArrayList<>();
        List<String> executed = new ArrayList<>();
        boolean sensitive = false;
        for (StatementSplitter.Fragment f : prepared.plan().fragments()) {
            DbSource start = starts.get(f.name());
            Gated gated;
            try {
                gated = gate.gate(f.sql(), start);
            } catch (Refused e) {
                throw unrunnable(subject, f, e);
            }
            DbSource runOn = gated.runOn() != null ? gated.runOn() : start;
            String semanticTableName = gated.semanticTableName() != null ? gated.semanticTableName() : f.semanticTables().iterator().next();
            // Masking 기록이 없는 적재의 컬럼은 조합 판정이 이름 그대로 읽어, 함수로 실은 컬럼이 같은 이름의 평문 컬럼으로 통한다.
            // 판정을 싣지 않은 관문이면 빈 되짚기로 남겨 그 조각의 컬럼을 모두 되짚지 못한 것으로 둔다.
            Map<String, String> maskingTrace = gated.maskingAliasTrace() != null ? gated.maskingAliasTrace() : Map.of();
            FederationQueryExecutor.LoadedSlice slice = federation.extractAndLoad(scope, userId, runOn,
                    new FederationQueryExecutor.Extraction(gated.sql(), f.name(), semanticTableName,
                            maskingTrace, gated.valueSources(), gated.semanticTableByTable()),
                    gated.lineageAliasTrace(), gated.selectSourceTables(), gated.concatenations(), null);
            if (!slice.loaded()) {
                // 잘린 표로 답을 만들지 않는다 — 한도 초과는 문장을 좁혀 쓰라는 신호다.
                throw new SliceRefused(sliceRefusal(subject, f, slice.rowCount(), substrate.getSliceMaxRows()));
            }
            if (f.scalar() && slice.rowCount() > 1) {
                // 원본 DB 는 이 문장을 거부하는데(단일 행 서브쿼리가 여러 행을 돌려줌), substrate 는 그중 한 행을 골라 조용히 답할 수
                // 있다 — 나눠 돌린 답이 원본이 거부할 문장에 답하지 않게, DB 가 문장을 거부한 것과 같은 거절로 낸다.
                throw new StatementRefusedException(scalarRefusal(subject, f, slice.rowCount()), null);
            }
            rewrites.addAll(gated.rewrites());
            executed.add(gated.sql().sql());
            sensitive |= gated.touchedSensitive();
        }
        return new Loaded(rewrites, sensitive, executed);
    }

    /**
     * @param codes   역매핑의 되짚기 — 적재 컬럼 뒤를 물리 컬럼으로 잇는다. agent 조립 결과가 타는 것과 같은 홉이다.
     *                Masking 에 쓰면 안 된다: 함수를 첫 컬럼 인자로 잇는다({@code COALESCE(nick_name, ssn)} → nick_name)
     * @param maskingJudged  Masking 판정의 유일한 재료 — 적재 컬럼 뒤를 조각의 Masking 되짚기로 잇고 조각 문장들(reach)이 붙는다
     * @param valueSources   조합 결과 컬럼 → 정책명을 단 원본 컬럼. 적재 컬럼에서 멈추지 않고 원본까지 잇는다
     */
    public record Lineage(LoadLineageRegistry.PhysicalTrace codes,
                           CodeMappingKeyResolver.LineageHop hop, LoadLineageRegistry.MaskingTrace maskingJudged,
                           Map<String, List<String>> valueSources) {
    }

    private Lineage lineageOf(String assemblySql, String userId, String scope) {
        FederationQueryExecutor.AssemblyPlan plan = federation.analyzeAssembly(userId, assemblySql);
        LoadLineageRegistry registry = substrate.lineage();
        LoadLineageRegistry.PhysicalTrace codes = registry.toPhysical(scope, assemblySql, plan.selectAliasTrace(),
                plan.selectSourceTables(), plan.concatenations(), plan.references());
        return new Lineage(codes, registry.hop(scope, plan.references()),
                registry.toMasking(scope, assemblySql, plan.maskingAliasTrace(), plan.selectSourceTables(),
                        plan.references()),
                registry.toValueSources(scope, plan.valueSources(), plan.references()));
    }

    /** 조합 결과에 역매핑을 걸며 넘긴다 — 흐름의 끝을 아는 원천이 남은 page 를 건너뛸 수 있게 받는 쪽의 뜻을 그대로 전한다. */
    private static final class Labeling implements SqlExecutor.RowBatchHandler {
        private final SqlExecutor.RowBatchHandler sink;
        private final ReverseCodeMappingApplier.BatchMapper mapper;
        private List<ColumnHeader> header = List.of();

        Labeling(SqlExecutor.RowBatchHandler sink, ReverseCodeMappingApplier.BatchMapper mapper) {
            this.sink = sink;
            this.mapper = mapper;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) throws Exception {
            header = columns != null ? columns : List.of();
            sink.onHeader(header);
        }

        @Override
        public void onBatch(List<Object[]> batch) throws Exception {
            if (mapper != null && batch != null && !batch.isEmpty()) {
                mapper.apply(header, batch);
            }
            sink.onBatch(batch);
        }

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
            sink.onRestSkipped(totalRows, lastRows);
        }

        List<ColumnHeader> columns() {
            return mapper == null ? header : ReverseCodeMappingApplier.retypeVarchar(header, mapper.mappedColumnIndices());
        }
    }

    // 문장을 쓴 사람이 고칠 수 있는 거절 — 관문·Query Scope·조각 한도, DB 가 문장을 거부한 것 — 만 문장으로 낸다. 그 밖의 추출·조립
    // 사고는 원문에 DB driver·내부 주소·경로가 실릴 수 있어 서버 사건으로 올리고, 원문은 오류 ID 가 붙은 오류 로그에 남는다.
    // 조립 실패만 형을 따로 둔다 — 조합 문장을 agent 가 쓴 호출자에게는 보관한 결과의 조립과 같은 고칠 입력이다.
    private static BusinessException failureOf(String subject, FederationException e) {
        String detail = subject + " 를 실행할 수 없습니다: " + e.getMessage();
        boolean refusal = switch (e.getKind()) {
            case GATE_BLOCKED, SCOPE_LIMIT -> true;
            case EXTRACTION_FAILED -> refusedByDatabase(e);
            case ASSEMBLY_FAILED -> false;
        };
        if (refusal) {
            return e.getKind() == FederationException.Kind.EXTRACTION_FAILED ? new ExtractionRefused(detail, e)
                    : new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
        }
        return e.getKind() == FederationException.Kind.ASSEMBLY_FAILED ? new AssemblyFailed(detail, e)
                : new BusinessException(ExceptionMessage.INTERNAL_ERROR, detail, e);
    }

    private static boolean refusedByDatabase(FederationException e) {
        for (Throwable t = e.getCause(); t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof BusinessException be) {
                return be.getHttpStatus().is4xxClientError();
            }
        }
        return false;
    }

    // 적재의 거부 문구(refusalReason)는 쓰지 않는다 — 조회 결과가 아래에 있고 다음 문장에서 합치라고 말하는데, 나눈 실행은
    // 조각을 조회로 돌려주지 않고 이어 쓸 다음 문장도 없다. 조회 갈래가 없으면 보관 공간 소진은 거부가 아니라 추출 실패로
    // 올라오므로, 여기 오는 거부는 한도 초과뿐이고 행 수는 끝까지 센 실수다.
    private static String sliceRefusal(String subject, StatementSplitter.Fragment fragment, long rows, int max) {
        return String.format("%s 에서 %s 이(가) %d행으로 보관 한도 %d행을 %d행 넘어 실행할 수 없습니다"
                        + " — 이 조각의 조건을 더 좁혀 다시 쓰세요.",
                subject, piece(fragment), rows, max, rows - max);
    }

    private static String scalarRefusal(String subject, StatementSplitter.Fragment fragment, long rows) {
        return String.format("%s 에서 %s 이(가) %d행을 돌려줘 실행할 수 없습니다 — 값 하나를 쓰는 자리의 서브쿼리는 한 행까지만"
                        + " 돌려줄 수 있습니다(단일 행 서브쿼리가 둘 이상의 행을 돌려줌). 조건·집계로 한 행이 되게 고치거나,"
                        + " 여러 값과 견주려면 IN 을 쓰세요.",
                subject, piece(fragment), rows);
    }

    // 조합 문장도 고객 DB 로 가는 문장과 같은 읽기 전용 판정을 지난다 — substrate 는 spill 하느라 로컬 파일시스템을 끌 수 없어,
    // external access 차단이 놓치는 파일 함수(sniff_csv)는 이 판정의 side-effect 함수 목록만 막는다(#8889). 조각을 적재하기 전에 본다.
    private void checkAssembly(String userId, String subject, String assemblySql) {
        SqlReadOnlyGuard.Verdict verdict = federation.checkAssemblyReadOnly(userId, assemblySql);
        if (!verdict.passed()) {
            throw new AssemblyCompileFailed(subject + " 의 조합 문장을 실행할 수 없습니다: " + verdict.reason());
        }
    }

    // 실행 전 거절은 형을 지킨다 — 일반 입력 오류로 접으면 보고서 갱신이 그것을 일시적 실패로 읽어 사유를 버리고 옛 스냅샷을 쥔다.
    // 한 source 문장이면 같은 거절이 그대로 화면까지 간다.
    private static BusinessException unrunnable(String subject, StatementSplitter.Fragment fragment, Refused refused) {
        String detail = subject + " 에서 " + piece(fragment) + " 을(를) 실행할 수 없습니다: " + refused.getMessage();
        if (refused.getCause() instanceof RefusedBeforeExecutionException before) {
            return new RefusedBeforeExecutionException(before.getExceptionMessage(), detail, before);
        }
        return new BusinessException(ExceptionMessage.INVALID_INPUT, detail);
    }

    // 괄호 subquery 조각의 이름(piece_N)은 시스템이 지은 것이라, 작성자가 알아보는 것은 그 조각이 읽는 Semantic Table 이다.
    private static String piece(StatementSplitter.Fragment fragment) {
        return String.join(", ", fragment.semanticTables()) + " 을(를) 읽는 조각 '" + fragment.name() + "'";
    }
}

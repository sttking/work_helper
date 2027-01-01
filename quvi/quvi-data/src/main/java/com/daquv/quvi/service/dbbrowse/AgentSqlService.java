package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.agent.nl2sql.tool.DbSourceFailure;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.AccessRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentFunctionRunner;
import com.daquv.quvi.service.document.DocumentFunctions;
import com.daquv.quvi.service.federation.AssemblyFunctionRefusal;
import com.daquv.quvi.service.federation.AssemblyFunctions;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.FederationSubstrate;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.LoadName;
import com.daquv.quvi.service.federation.TypeConformanceMapper;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.sl.SqlSourceRouter;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.AccessDisclosure;
import com.daquv.quvi.service.sql.access.AccessNotices;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.ConvertedSqlRejectedException;
import com.daquv.quvi.service.sql.CrossSourceRejectedException;
import com.daquv.quvi.service.sql.OutsideSemanticSchemaException;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.SqlReadOnlyGuard;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.queryguard.gate.similarity.Neighbor;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.util.Hashes;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 질의 agent 밖에서 agent 가 쓴 SELECT 하나를 돈다 — 콘솔 agent 와 MCP 데이터 표면의 ExecuteSql, MakeDataResponse 의 SQL 표,
 * Eval Case 를 남기기 전 Gold SQL 확인이 모두 여기를 지난다. 질의 agent 와 같은 것을 같은 순서로 한다: 문서 함수는 Document Index 에서,
 * 분석 함수는 보관한 결과 위에서 펼치고, 보관한 이름만 짚은 문장은 substrate 에서 조립하고, 나머지는 관문을 지나 Query Guard
 * 판정을 받은 뒤 고객 DB 에서 돈다. Federation SQL 은 질의 agent 와 달리 조각으로 나눠 돈다 — 저장된 문장과 같은 분할이다.
 * 결과는 읽는 사람의 Masking 으로 가린다.
 *
 * <p>Query Scope 는 부르는 쪽이 정한다 — 질문이 없는 자리라 세션 하나가 Query Scope 하나고, 그 안에서 보관한 결과는 보관한
 * 신원(사람·Universe·Request Attributes)으로만 읽힌다. 마지막으로 쓴 뒤 {@code quvi.agent-sql.scope-idle-minutes} 가 지나면
 * 보관한 결과를 버린다.
 */
@Slf4j
@Service
public class AgentSqlService {

    public static final String LOAD_UNAVAILABLE = "load_unavailable";
    public static final String CROSS_SOURCE = "cross_source_not_supported";
    public static final String PREDICTED_TIMEOUT = "predicted_timeout";
    // Guard Rule 거절은 느리다는 예측이 아니다 — predicted_timeout 으로 적으면 Trace 를 읽는 운영자가 유사도 임계·pool 을 만진다.
    public static final String GUARD_RULE_REFUSED = "guard_rule_refused";
    public static final String ASSEMBLY_FAILED = "assembly_failed";
    public static final String SCOPE_LIMIT = "scope_limit";
    // 질의 agent 의 ExecuteSql 과 같은 code 다.
    public static final String STORED_NAME_WITH_LOAD = "stored_name_with_load";
    public static final String STORED_NAME_MISSING = "stored_name_missing";
    // 도구 응답 봉투와 같은 code 다.
    public static final String INVALID_ARGUMENT = "INVALID_ARGUMENT";
    public static final String SQL_EXECUTION_ERROR = "SQL_EXECUTION_ERROR";

    private final DbBrowseService dbBrowseService;
    private final SettingService settingService;
    private final ObjectProvider<QueryGuardGateService> queryGuardGate;
    private final FederationQueryExecutor federation;
    private final FederationSubstrate substrate;
    private final SqlSourceRouter sourceRouter;
    private final ReverseCodeMappingApplier reverseCodeMappingApplier;
    private final AccessShapingService accessShapingService;
    private final DocumentFunctionRunner documentFunctionRunner;
    private final ObjectProvider<FederationSqlRunner> federationSqlRunner;
    private final long scopeIdleMs;
    private final Clock clock;

    // Query Scope → 마지막으로 쓴 시각. 보관이 하나라도 생긴 자리만 든다.
    private final ConcurrentMap<String, Long> scopeLastUse = new ConcurrentHashMap<>();

    @Autowired
    public AgentSqlService(DbBrowseService dbBrowseService, SettingService settingService,
                           ObjectProvider<QueryGuardGateService> queryGuardGate, FederationQueryExecutor federation,
                           FederationSubstrate substrate, SqlSourceRouter sourceRouter,
                           ReverseCodeMappingApplier reverseCodeMappingApplier,
                           AccessShapingService accessShapingService, DocumentFunctionRunner documentFunctionRunner,
                           ObjectProvider<FederationSqlRunner> federationSqlRunner,
                           @Value("${quvi.agent-sql.scope-idle-minutes:30}") long scopeIdleMinutes) {
        this(dbBrowseService, settingService, queryGuardGate, federation, substrate, sourceRouter, reverseCodeMappingApplier,
                accessShapingService, documentFunctionRunner, federationSqlRunner, scopeIdleMinutes, Clock.systemUTC());
    }

    AgentSqlService(DbBrowseService dbBrowseService, SettingService settingService,
                    ObjectProvider<QueryGuardGateService> queryGuardGate, FederationQueryExecutor federation,
                    FederationSubstrate substrate, SqlSourceRouter sourceRouter,
                    ReverseCodeMappingApplier reverseCodeMappingApplier, AccessShapingService accessShapingService,
                    DocumentFunctionRunner documentFunctionRunner, ObjectProvider<FederationSqlRunner> federationSqlRunner,
                    long scopeIdleMinutes, Clock clock) {
        this.dbBrowseService = dbBrowseService;
        this.settingService = settingService;
        this.queryGuardGate = queryGuardGate;
        this.federation = federation;
        this.substrate = substrate;
        this.sourceRouter = sourceRouter;
        this.reverseCodeMappingApplier = reverseCodeMappingApplier;
        this.accessShapingService = accessShapingService;
        this.documentFunctionRunner = documentFunctionRunner;
        this.federationSqlRunner = federationSqlRunner;
        this.scopeIdleMs = Math.max(1, scopeIdleMinutes) * 60_000L;
        this.clock = clock;
    }

    /** 세션 하나의 Query Scope 이름 — 보관본은 여기에 읽는 신원을 더한 이름에 산다. 세션이 없으면 null — 그 호출은 보관하지 않는다. */
    public static String sessionScope(String surface, String sessionId) {
        return sessionId == null || sessionId.isBlank() ? null : "agent-sql:" + surface + ":" + sessionId;
    }

    /**
     * @param connection      문장이 semantic table 을 짚지 않았을 때 도는 기본 자리
     * @param versionId       null 이면 연결의 Universe main
     * @param queryScope      보관한 결과가 사는 자리. null 이면 보관도 분석 함수도 없다 — 호출 사이에 아무것도 들지 않는 자리다
     * @param readChars       {@code DOCUMENT_READ} 한 번의 글자 수 — {@link DocumentFunctionRunner#readChars}
     */
    public record Statement(DbSource connection, String userId, Long versionId, String sql, String queryScope,
                            boolean load, int readChars) {

        public static Statement of(DbSource connection, String userId, Long versionId, String sql) {
            return new Statement(connection, userId, versionId, sql, null, false, DocumentFunctionRunner.readChars(null));
        }

        public Statement inScope(String queryScope, boolean load, int readChars) {
            return new Statement(connection, userId, versionId, sql, queryScope, load, readChars);
        }

        Statement atVersion(Long resolvedVersionId) {
            return new Statement(connection, userId, resolvedVersionId, sql, queryScope, load, readChars);
        }
    }

    /**
     * @param load      보관을 청한 호출에만 — 아니면 null
     * @param breakdown 그 문장의 조회 기준 표(agent 가 쓴 어휘). source 마다 나눠 돈 Federation SQL 도 나누기 전 쓴 문장의 것이다.
     *                  분해하지 못한 문장(문서 함수 포함)은 null
     */
    public record Result(SqlQueryResultDto rows, Load load, JsonNode breakdown) {

        public Result(SqlQueryResultDto rows, Load load) {
            this(rows, load, null);
        }
    }

    /**
     * @param loadedTable   보관한 이름. null 이면 보관하지 못했다 — {@code refusal} 이 까닭이고 행은 그대로 왔다
     * @param storedAsCodes 행에는 이름으로 보였지만 보관본에는 코드로 남은 컬럼 — 조립 문장에는 코드로 쓴다
     * @param rowCount      추출한 전체 행 수 — 원본을 끝까지 읽어 센 정확한 값이다(돌려준 행 page 의 수가 아니다)
     */
    public record Load(String loadedTable, List<Map<String, Object>> loadedColumns, List<String> storedAsCodes,
                       long rowCount, String refusal) {
    }

    /** 실행하지 않고(또는 실행이 끊겨) 돌려주는 거절 — {@link #code()} 가 agent 에게 가는 오류 code 다. */
    public static final class Refusal extends RuntimeException {

        private final String code;

        public Refusal(String code, String message) {
            this(code, message, null);
        }

        public Refusal(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /**
     * {@code offset} 자리부터 {@code maxRows} 행. 거부는 {@link Refusal}, 관문의 거부는 {@code BusinessException} 이다.
     *
     * @param keepDecimal true 면 {@code BigDecimal} 셀을 문자열로 바꾸지 않는다 — 값으로 계산하는 호출자용
     */
    public Result read(Statement requested, int offset, int maxRows, boolean keepDecimal) {
        String sql = requested.sql();
        // 문서 함수는 고객 DB 의 표와 섞이지 않는다 — Semantic Layer 해소보다 먼저 가른다.
        if (DocumentFunctions.mentions(sql)) {
            if (requested.load()) {
                throw new Refusal(INVALID_ARGUMENT, "A DOCUMENT_SEARCH or DOCUMENT_READ statement is not stored — call it without load.");
            }
            return new Result(documents(requested, offset, maxRows, keepDecimal), null);
        }
        // Version 은 문장 하나에 한 번 푼다 — 관문만 main 을 풀고 조립의 역매핑에 null 을 넘기면 "Code Mapping 없음" 으로
        // 읽혀, 보관본에 코드로 남은 컬럼이 조립 결과에서도 코드로 나간다.
        Statement s = requested.versionId() != null ? requested : requested.atVersion(
                dbBrowseService.resolvedVersionId(requested.connection(), requested.userId(), null));
        // 보관·조립 판정보다 먼저 가른다 — 조각 본문은 소스 방언이라 DuckDB 로 읽는 조립 판정에 넘기지 않는다.
        // 분석 함수 호출을 실은 문장은 질의 agent 와 같이 나누지 않는다 — 나눠 돌면 호출이 계산되지 않은 채 substrate 로
        // 가므로, 함수의 거절(입력을 load 로 먼저 보관하라)을 받게 한다.
        boolean fitCall = mentionsFitFunction(sql);
        SplitAttempt split = fitCall ? new SplitAttempt(Optional.empty(), null) : federationSqlPlan(s);
        Optional<FederationSqlRunner.Prepared> federationSql = split.prepared();
        if (federationSql.isPresent()) {
            if (s.load()) {
                throw new Refusal(INVALID_ARGUMENT, "A Federation SQL statement is not stored — call it without load.");
            }
            return readFederationSql(s, federationSql.get(), offset, maxRows, keepDecimal);
        }
        String scope = keptScope(s);
        if (s.load() && scope == null) {
            throw new Refusal(LOAD_UNAVAILABLE,
                    "This connection does not keep results between calls — call without load and query each batch separately.");
        }
        String expanded = null;
        AssemblyFunctions functions = null;
        if (fitCall) {
            if (s.load() || scope == null) {
                throw new Refusal(AssemblyFunctionRefusal.OUTSIDE_ASSEMBLY, scope == null
                        ? "This connection does not keep results between calls, so a fit function (LOGISTIC_FIT, LINEAR_FIT, "
                                + "COX_FIT, KMEANS_FIT) cannot run here."
                        : "A fit function (LOGISTIC_FIT, LINEAR_FIT, COX_FIT, KMEANS_FIT) runs only in a SELECT without "
                                + "load that reads stored results — first run the SELECT that gives its input with load=true");
            }
            touch(scope);
            functions = new AssemblyFunctions(substrate, () -> userCatalog(s));
            try {
                expanded = functions.expand(scope, sql);
            } catch (AssemblyFunctionRefusal refusal) {
                throw new Refusal(refusal.code(), refusal.getMessage());
            }
        }
        Refusal storedNameRefusal = refuseStoredNamesBoundForSource(s, scope);
        if (storedNameRefusal != null) {
            if (functions != null) {
                functions.discard(scope);
            }
            throw storedNameRefusal;
        }
        // 조립 판정은 Semantic Layer 해소보다 먼저다 — 해소를 태우면 보관한 이름이 물리 표 이름으로 바뀐다.
        if (!s.load() && scope != null) {
            Optional<Result> assembled;
            try {
                assembled = assemble(s, scope, expanded != null ? expanded : sql, offset, maxRows, keepDecimal);
            } catch (RuntimeException e) {
                // 돌지 못한 문장의 계산 표는 어떤 결과에도 짚이지 않은 채 보관명으로 남는다.
                if (functions != null) {
                    functions.discard(scope);
                }
                throw e;
            }
            if (assembled.isPresent()) {
                Result result = assembled.get();
                // 펼친 문장에는 호출 대신 계산 표 이름만 있다 — 그것을 분해하면 입력의 조건이 표에서 사라진다.
                return expanded == null ? result : new Result(result.rows(), result.load(),
                        federation.analyzeAssembly(s.userId(), sql).clauseBreakdown());
            }
        }
        if (expanded != null) {
            functions.discard(scope);
            throw new Refusal(AssemblyFunctionRefusal.OUTSIDE_ASSEMBLY, AssemblyFunctions.notAssembledReason(expanded));
        }
        DbBrowseService.AgentStatement statement;
        try {
            statement = dbBrowseService.agentStatement(s.connection(), s.userId(), sql, s.versionId(),
                    keepDecimal);
        } catch (OutsideSemanticSchemaException e) {
            // 거부 등급을 그대로 싣는다 — 문장을 고치면 풀리는 거부라 권한 거부·실행 오류와 섞이면 고칠 곳을 잃는다.
            throw new Refusal(e.refusal().code(), e.getMessage());
        } catch (CrossSourceRejectedException e) {
            // 소스가 갈린 문장이 왜 나뉘지 않았는지 말해야 쓴 쪽이 고칠 조각을 안다 — 이 경로는 질의 agent 가 아니다.
            if (split.problem() == null) {
                throw e;
            }
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    e.getMessage() + " — 나눌 수 없습니다: " + split.problem());
        }
        if (s.load()) {
            return load(s, scope, statement, maxRows);
        }
        // 이어 읽기는 같은 문장을 다시 돈다 — 판정은 매번 받되, 창을 씌운 재실행 시간은 그 문장의 비용이 아니라 남기지 않는다.
        SqlQueryResultDto rows;
        try {
            QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate.getIfAvailable(),
                    statement.judgedSql(offset, maxRows), statement.connection(), s.userId(), null,
                    QueryGuardGateService.Stage.BLOCK);
            if (admission.blocked()) {
                log.info("Query Guard gate BLOCK (agent SQL): userId={}, reason={}", s.userId(),
                        admission.decision().getErrorMessageText());
                throw blocked(admission.decision());
            }
            rows = admission.run(clock, offset == 0, clearance -> statement.read(offset, maxRows, clearance));
        } catch (Refusal e) {
            throw e;
        } catch (RuntimeException e) {
            // BusinessException 만 감싼다 — 그 밖의 실패를 감싸면 MakeDataResponse 가 driver 원문을 바깥 client 에 낸다.
            throw columnDeniedOr(statement, s, e,
                    e instanceof BusinessException && DbSourceFailure.rejectedByDb(e) ? converted(statement, e) : e);
        }
        return new Result(rows, null, breakdownOf(statement));
    }

    // 관문의 1차 분석이 이미 semantic 이름으로 접어 낸 분해다 — 분석을 다시 돌지 않는다.
    private static JsonNode breakdownOf(DbBrowseService.AgentStatement statement) {
        SemanticSqlGateway.Rewritten rewritten = statement.rewritten();
        return rewritten.firstPass() == null ? null : rewritten.firstPass().getClauseBreakdown();
    }

    /** @param problem 나누려다 모양이 틀렸을 때의 까닭 — 나눌 모양이 아니었거나 판정이 사고로 끊겼으면 null */
    private record SplitAttempt(Optional<FederationSqlRunner.Prepared> prepared, String problem) {
    }

    /** 소스마다 조각으로 나눌 Federation SQL 이면 그 분할. 나누지 못하면 비어 있다 — 단일 소스 경로가 판정하고 거절한다. */
    private SplitAttempt federationSqlPlan(Statement s) {
        FederationSqlRunner runner = federationSqlRunner == null ? null : federationSqlRunner.getIfAvailable();
        if (runner == null || s.versionId() == null || !FederationSqlRunner.mightBeFederationSql(s.sql())) {
            return new SplitAttempt(Optional.empty(), null);
        }
        try {
            return new SplitAttempt(runner.prepare(s.sql(), s.versionId()), null);
        } catch (IllegalArgumentException e) {
            log.debug("Federation SQL 로 나누지 못함 - userId: {}, err: {}", s.userId(), e.toString());
            return new SplitAttempt(Optional.empty(), e.getMessage());
        } catch (RuntimeException e) {
            // 서브쿼리를 품은 단일 소스 문장도 여기를 지난다 — 나누기 판정의 사고가 그 실행까지 막지 않게 한다.
            log.debug("Federation SQL 로 나누지 못함 - userId: {}, err: {}", s.userId(), e.toString());
            return new SplitAttempt(Optional.empty(), null);
        }
    }

    /**
     * 조각마다 이 경로의 관문(Semantic Layer 해소·Access Shaping)을 지나 자기 소스에서 추출하고, 조립은 substrate 에서 돈다.
     * Query Guard 는 추출마다 받는다. 적재는 이 호출 한 번의 범위라 세션의 보관본과 섞이지 않는다.
     */
    private Result readFederationSql(Statement s, FederationSqlRunner.Prepared prepared, int offset, int maxRows,
                                      boolean keepDecimal) {
        PieceGates gates = new PieceGates(s, keepDecimal);
        List<Object[]> kept = new ArrayList<>();
        RowWindow window = new RowWindow(new Keep(kept), offset, maxRows);
        FederationSqlRunner.Streamed streamed;
        try {
            streamed = federationSqlRunner.getObject().runStreaming(prepared, s.versionId(), s.userId(),
                    s.queryScope() != null ? s.queryScope() : "agent-sql", "이 SQL", gates::gate, window);
        } catch (FederationSqlRunner.AssemblyFailed e) {
            // 조합 문장은 agent 가 쓴 그대로 substrate 에서 돈다 — 보관한 결과의 조립과 같은 code·원문으로 돌려준다. 관문을 지나지
            // 않는 그 문장이 조각이 가린 컬럼을 짚었으면 "그런 컬럼 없음" 이 유일한 신호라, 조각이 모은 열 규칙으로 가른다.
            throw columnDeniedOr(AccessDenialGrade.fromDbError(gates.columnRuleTables, gates.appliedRewrites,
                    e.failure()), s, assemblyRefusal(e.failure(), gates.touchesMasked()));
        } catch (FederationSqlRunner.ExtractionRefused e) {
            BusinessException withoutRowValues = AccessDenialGrade.withoutRowValues(gates.accessApplied,
                    gates.accessRules, e.failure());
            BusinessException withoutValues = withoutRowValues == null && gates.touchesMasked()
                    ? AccessDenialGrade.withoutMaskedValues(e.failure()) : withoutRowValues;
            throw columnDeniedOr(gates.columnDeniedInLastPiece(e.failure()), s, withoutValues == null ? e
                    : new BusinessException(ExceptionMessage.INVALID_INPUT, withoutValues.getMessage()));
        }
        // 가릴 판정은 조립 결과의 계보로 원본 컬럼까지 이어서 내린다 — 계보는 흐름이 끝나야 나와서 page 를 모은 뒤에 가린다.
        String scanned = FederationSqlRunner.maskingScanText(streamed.fragmentSql(), streamed.assemblySql());
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(
                dbBrowseService.maskCatalog(s.connection(), s.userId()), scanned, streamed.maskingTrace());
        DbBrowseService.PreviewCollector collector = new DbBrowseService.PreviewCollector(keepDecimal);
        SqlExecutor.RowBatchHandler out = DbBrowseService.masked(collector, masker);
        try {
            out.onHeader(streamed.columns());
            out.onBatch(kept);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        SqlQueryResultDto rows = new SqlQueryResultDto(collector.columns(), collector.rows(), window.truncated(),
                gates.accessApplied, AccessNotices.build(gates.accessApplied, gates.distortions),
                AccessDisclosure.of(gates.accessRules), List.copyOf(gates.resolvedNames));
        return new Result(rows, null, streamed.breakdown());
    }

    /** 한 문장의 조각들이 지나는 관문 — 조각마다 풀린 이름과 걸린 셰이핑을 문장 하나의 사실로 모은다. */
    private final class PieceGates {
        private final Statement statement;
        private final boolean keepDecimal;
        private boolean accessApplied;
        private final List<DbBrowseService.AgentStatement> pieces = new ArrayList<>();
        private final Set<String> distortions = new LinkedHashSet<>();
        private final List<AccessShaper.AppliedRule> accessRules = new ArrayList<>();
        // 조각마다 같은 이름이 풀릴 수 있다 — 문장 하나의 치환으로 한 번씩만 알린다.
        private final Set<SqlQueryResultDto.ResolvedName> resolvedNames = new LinkedHashSet<>();
        private AccessDenialGrade.ColumnRuleTables columnRuleTables = AccessDenialGrade.ColumnRuleTables.NONE;
        private final List<SqlAnalysisService.AppliedRewrite> appliedRewrites = new ArrayList<>();

        private PieceGates(Statement statement, boolean keepDecimal) {
            this.statement = statement;
            this.keepDecimal = keepDecimal;
        }

        /** 관문을 지난 조각 중 하나라도 가릴 컬럼을 짚었나 — 조립 문장은 적재 이름만 짚어 조각으로 본다. */
        boolean touchesMasked() {
            return pieces.stream().anyMatch(DbBrowseService.AgentStatement::touchesMasked);
        }

        // 조각은 하나씩 관문과 추출을 지나 DB 가 거부한 것은 마지막 조각이다. 모은 규칙으로 가르면 그 조각의 오타가 다른 조각이
        // 가린 이름과 같을 때 권한 거부로 읽힌다.
        AccessDenialGrade.ColumnDenied columnDeniedInLastPiece(Throwable error) {
            return pieces.isEmpty() ? null : pieces.get(pieces.size() - 1).columnDenied(error);
        }

        FederationSqlRunner.Gated gate(String pieceSql, DbSource start) {
            DbBrowseService.AgentStatement piece;
            try {
                piece = dbBrowseService.agentStatement(start, statement.userId(), pieceSql, statement.versionId(),
                        keepDecimal);
            } catch (AccessRefusalException e) {
                // 권한 거부는 등급 그대로 도구 응답까지 가야 한다 — 조각 거부로 접으면 입력 오류로 읽혀 원인 layer 를 짚지 못한다.
                throw e;
            } catch (BusinessException e) {
                throw new FederationSqlRunner.Refused(e.getMessage(), e);
            }
            pieces.add(piece);
            SemanticSqlGateway.Executable shaping = piece.shaping();
            accessApplied |= shaping.accessApplied();
            distortions.addAll(shaping.distortionContexts());
            accessRules.addAll(shaping.accessRules());
            columnRuleTables = columnRuleTables.plus(AccessDenialGrade.columnRuleTables(shaping));
            SemanticSqlGateway.Rewritten rewritten = piece.rewritten();
            appliedRewrites.addAll(rewritten.names());
            resolvedNames.addAll(DbBrowseService.toResolvedNames(rewritten));
            String semanticTableName = rewritten.route() == null || rewritten.route().semanticTableNames().isEmpty() ? null
                    : rewritten.route().semanticTableNames().get(0);
            return new FederationSqlRunner.Gated(piece.executable(), piece.connection(), semanticTableName,
                    rewritten.route() == null ? null : LoadLineageRegistry.semanticTableByTable(
                            rewritten.names(), rewritten.route()),
                    rewritten.lineageAliasTrace(), rewritten.selectSourceTables(), rewritten.concatenations(),
                    List.of(), false, shaping.loadMaskingTrace(rewritten), rewritten.valueSources());
        }
    }

    // 열 권한이 걸린 실행의 "그런 컬럼 없음" 은 도구 실패가 아니라 질의 agent 와 같은 등급의 정책 응답이다 — 실행 오류로 흘리면
    // 읽는 쪽이 스키마에 있는 이름이 없다는 말을 자기 SQL 탓으로 읽고 같은 SQL 을 고쳐 쓴다. DB 원문은 정책 문구 뒤에 곁들인다.
    private static RuntimeException columnDeniedOr(DbBrowseService.AgentStatement statement, Statement s,
                                                   Throwable error, RuntimeException otherwise) {
        return columnDeniedOr(statement.columnDenied(error), s, otherwise);
    }

    private static RuntimeException columnDeniedOr(AccessDenialGrade.ColumnDenied denied, Statement s,
                                                   RuntimeException otherwise) {
        if (denied == null) {
            return otherwise;
        }
        log.info("agent SQL 열 권한 추정 거부 - userId: {}, column: {}", s.userId(), denied.reported());
        return new Refusal(AccessDenialGrade.ACCESS_COLUMN_DENIED, denied.detail());
    }

    // 실패의 등급·문구는 그대로 두고 셰이핑 전 본문과 걸린 규칙의 이름표만 얹는다 — 본문을 읽지 않는 호출자(MakeDataResponse)에게는 같은 실패다.
    private static ConvertedSqlRejectedException converted(DbBrowseService.AgentStatement statement,
                                                           RuntimeException error) {
        ExceptionMessage kind = error instanceof BusinessException be && be.getExceptionMessage() != null
                ? be.getExceptionMessage() : ExceptionMessage.SQL_EXECUTION_FAILED;
        BusinessException withoutRowValues = AccessDenialGrade.withoutRowValues(statement.shaping(), error);
        BusinessException withoutValues = withoutRowValues == null && statement.touchesMasked()
                ? AccessDenialGrade.withoutMaskedValues(error) : withoutRowValues;
        String message = withoutValues != null ? withoutValues.getMessage() : error.getMessage();
        return new ConvertedSqlRejectedException(kind, message, error, statement.rewritten().sql(),
                statement.shaping().accessApplied(), AccessDisclosure.of(statement.shaping().accessRules()));
    }

    private SqlQueryResultDto documents(Statement s, int offset, int maxRows, boolean keepDecimal) {
        SqlResult rows;
        try {
            rows = documentFunctionRunner.run(settingService.universeIdOf(s.userId()), s.versionId(), s.sql(),
                    s.readChars());
        } catch (DocumentFunctionRunner.Refusal refusal) {
            throw new Refusal(refusal.code(), refusal.getMessage());
        }
        DbBrowseService.PreviewCollector collector = new DbBrowseService.PreviewCollector(keepDecimal);
        RowWindow window = new RowWindow(collector, offset, maxRows);
        try {
            window.onHeader(rows.columns());
            window.onBatch(rows.rows());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return plain(collector, window.truncated());
    }

    /**
     * 보관 이름을 읽는 문장이 소스로 갈 처지면 소스에 닿기 전의 거절 — 보관 이름은 이 Query Scope 의 substrate 에만 있어, 소스에서는
     * '없는 표' 라는 물리 오류가 되고 agent 는 그 오류로 무엇을 고칠지 모른다.
     *
     * @return 보관 이름을 읽지 않거나 읽는 보관 이름이 모두 이 Query Scope 에 있으면(조립 판정으로 넘김) null
     */
    private Refusal refuseStoredNamesBoundForSource(Statement s, String scope) {
        Set<String> read = storedNamesRead(s);
        if (read.isEmpty()) {
            return null;
        }
        if (s.load()) {
            // load 는 추출의 의도다 — 추출로 가르면 보관 이름이 소스로 간다.
            return new Refusal(STORED_NAME_WITH_LOAD, "load=true is only for a SELECT over source tables — a result"
                    + " made from stored results (" + String.join(", ", read) + ") cannot be stored again. Run a SELECT"
                    + " that reads stored results without load: it runs over what is stored. A column a later step"
                    + " needs is defined with WITH in that same statement; as a fit function input, pass a"
                    + " parenthesized SELECT: LINEAR_FIT((SELECT … FROM <loadedTable>), …).");
        }
        Map<String, String> loaded = new LinkedHashMap<>();
        if (scope != null) {
            for (String name : substrate.loadedNames(scope)) {
                loaded.put(name.toLowerCase(Locale.ROOT), name);
            }
        }
        List<String> missing = new ArrayList<>();
        for (String name : read) {
            if (!loaded.containsKey(name.toLowerCase(Locale.ROOT))) {
                missing.add(name);
            }
        }
        if (missing.isEmpty()) {
            return null;
        }
        if (scope == null) {
            return new Refusal(STORED_NAME_MISSING, "Not a stored result: " + String.join(", ", missing)
                    + " — this connection does not keep results between calls. Query the source tables directly.");
        }
        return new Refusal(STORED_NAME_MISSING, "Not a stored result of this session: " + String.join(", ", missing)
                + " — what is stored is dropped once the session goes unused for a while. Run the SELECT over the"
                + " source tables again with load=true and read the loadedTable it returns"
                + (loaded.isEmpty() ? "" : "; stored now: " + String.join(", ", loaded.values())));
    }

    // 표 자리의 이름만 본다 — 글자로 훑으면 federation_ 으로 시작하는 열 이름·별칭과 안쪽 WITH 이름까지 보관 이름으로 잡아
    // 정상 문장을 막는다. 어느 방언으로도 읽지 못한 문장은 막지 않는다: 잘못 막는 것이 소스로 보내던 이전 동작보다 나쁘다.
    private Set<String> storedNamesRead(Statement s) {
        String sql = s.sql();
        if (sql == null || !sql.toLowerCase(Locale.ROOT).contains(LoadName.PREFIX)) {
            return Set.of();
        }
        // 보관 이름의 꼴이어도 이 version 의 semantic table 이름(논리·물리)이면 보관본이 아니다 — 적재 이름을 지을 때 피하는
        // 이름이 이 집합이라, 진짜 보관 이름이 여기 걸리는 일은 없다.
        Set<String> semanticNames = new LinkedHashSet<>();
        sourceRouter.reservedNames(s.versionId()).forEach(n -> semanticNames.add(n.toLowerCase(Locale.ROOT)));
        Set<String> out = new LinkedHashSet<>();
        for (String table : tablesRead(s, sql)) {
            if (LoadName.looksLoaded(table) && !semanticNames.contains(table.toLowerCase(Locale.ROOT))) {
                out.add(table);
            }
        }
        return out;
    }

    /** 문장이 읽는 표 이름 — substrate 방언으로 읽고, 읽지 못하거나 표가 없으면 연결의 방언으로 읽는다. 둘 다 못 읽으면 비어 있다. */
    private static Set<String> tablesRead(Statement s, String sql) {
        String sourceDialect = s.connection() == null || s.connection().getDbType() == null ? null
                : s.connection().resolveDialect();
        for (String token : new String[] {"duckdb", sourceDialect}) {
            if (token == null) {
                continue;
            }
            try {
                Dialect readAs = Dialect.of(token);
                List<String> tables = SqlReferences.extract(SqlAst.parseOne(sql, readAs), readAs, null).tables();
                // `TOP (10) * FROM t` 는 substrate 방언에서 곱셈으로 읽혀 오류 없이 표만 사라진다.
                if (!tables.isEmpty()) {
                    return new LinkedHashSet<>(tables);
                }
            } catch (RuntimeException e) {
                // 다음 방언으로 읽어 본다.
            }
        }
        return Set.of();
    }

    /** 보관한 이름만 짚은 문장이면 substrate 에서 돈 결과, 보관본을 짚지 않았으면 empty. 둘이 섞이면 거절이다. */
    private Optional<Result> assemble(Statement s, String scope, String sql, int offset, int maxRows,
                                      boolean keepDecimal) {
        Set<String> loaded = substrate.loadedNames(scope);
        if (loaded.isEmpty()) {
            return Optional.empty();
        }
        touch(scope);
        FederationQueryExecutor.AssemblyPlan plan = federation.analyzeAssembly(s.userId(), sql);
        Set<String> loadedLower = new LinkedHashSet<>();
        loaded.forEach(n -> loadedLower.add(n.toLowerCase(Locale.ROOT)));
        // substrate 방언으로 읽지 못한 문장은 참조가 비어 온다 — 그대로 조립이 아니라고 보면 보관한 이름이 소스로 간다.
        boolean unread = plan.references().isEmpty();
        Set<String> references = unread ? tablesRead(s, sql) : plan.references();
        List<String> unknown = new ArrayList<>();
        for (String ref : references) {
            if (!loadedLower.contains(ref.toLowerCase(Locale.ROOT))) {
                unknown.add(ref);
            }
        }
        if (unknown.size() == references.size()) {
            return Optional.empty();
        }
        if (!unknown.isEmpty()) {
            throw new Refusal(CROSS_SOURCE, "보관해 둔 결과와 아직 조회하지 않은 테이블(" + String.join(", ", unknown)
                    + ")을 한 문장에서 함께 읽을 수 없습니다. 그 테이블을 먼저 따로 조회해 보관한 뒤 합치세요.");
        }
        if (unread) {
            // 되짚기가 비어 있어 돌리면 Masking 이 걸리지 않는다 — substrate 가 받아 줄 문장이어도 돌리지 않는다.
            throw unreadAssembly(sql);
        }
        // 조립도 고객 DB 로 가는 문장과 같은 읽기 전용 판정을 지난다 — 보관한 이름을 짚는 DROP·CREATE OR REPLACE 가
        // 세션의 보관본을 바꾸면 안 되고, substrate 의 executeQuery 는 문장을 돌린 뒤에야 결과가 없다고 던진다.
        SqlReadOnlyGuard.Verdict verdict = federation.checkAssemblyReadOnly(s.userId(), sql);
        if (!verdict.passed()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, verdict.reason());
        }
        LoadLineageRegistry lineage = substrate.lineage();
        LoadLineageRegistry.PhysicalTrace physical = lineage.toPhysical(scope, sql, plan.selectAliasTrace(),
                plan.selectSourceTables(), plan.concatenations(), plan.references());
        ReverseCodeMappingApplier.BatchMapper mapper = reverseCodeMappingApplier.newBatchMapper(s.userId(),
                s.versionId(), new ReverseCodeMappingApplier.Evidence(physical.aliasTrace(), physical.concatenations(),
                        lineage.hop(scope, plan.references())));
        // 조립 문장은 적재 컬럼 이름만 짚는다 — 별칭·가공식으로 실은 민감 컬럼은 추출의 Masking 되짚기로 옮겨야 보인다.
        LoadLineageRegistry.MaskingTrace masking = lineage.toMasking(scope, sql, plan.maskingAliasTrace(),
                plan.selectSourceTables(), plan.references());
        SensitiveMasker.Catalog catalog = dbBrowseService.maskCatalog(s.connection(), s.userId());
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog, sql, masking.aliasTrace(),
                masking.reach());
        DbBrowseService.PreviewCollector collector = new DbBrowseService.PreviewCollector(keepDecimal);
        RowWindow window = new RowWindow(DbBrowseService.relabeled(DbBrowseService.masked(collector, masker), mapper),
                offset, maxRows);
        try {
            federation.assembleStreaming(scope, sql, window);
        } catch (FederationQueryExecutor.FederationException e) {
            throw assemblyRefusal(e, SensitiveMasker.touchesSensitive(catalog, sql, masking.aliasTrace())
                    || SensitiveMasker.touchesSensitive(catalog, masking.reach(), null));
        }
        collector.retypeLabeled(mapper);
        LoadLineageRegistry.AccessFacts access = lineage.accessOf(scope, plan.references());
        SqlQueryResultDto rows = new SqlQueryResultDto(collector.columns(), collector.rows(), window.truncated(),
                access.applied(), AccessNotices.build(access.applied(), access.distortions()),
                AccessDisclosure.of(access.rules()), List.of());
        return Optional.of(new Result(rows, null, plan.clauseBreakdown()));
    }

    /** 고객 DB 에서 한 번 읽어 Query Scope 에 보관하고, 같은 읽기의 앞 page 를 함께 낸다. */
    private Result load(Statement s, String scope, DbBrowseService.AgentStatement statement, int maxRows) {
        touch(scope);
        SemanticSqlGateway.Rewritten rewritten = statement.rewritten();
        String semanticTableName = rewritten.route() == null || rewritten.route().semanticTableNames().isEmpty() ? null
                : rewritten.route().semanticTableNames().get(0);
        String loadName = federation.deriveLoadName(scope,
                semanticTableName != null ? semanticTableName : firstOf(rewritten.tableReferences()),
                sourceRouter.reservedNames(s.versionId()));
        DbBrowseService.PreviewCollector collector = statement.collector();
        DbBrowseService.Presented presented = statement.presented(collector);
        RowWindow window = new RowWindow(presented.handler(), 0, maxRows);
        FederationQueryExecutor.LoadedSlice loaded;
        try {
            // Query Guard 는 추출 관문이 판정한다 — 추출의 단계(관측·차단)를 따른다.
            loaded = federation.extractAndLoad(scope, s.userId(), statement.connection(),
                    new FederationQueryExecutor.Extraction(statement.executable(), loadName, semanticTableName,
                            statement.shaping().loadMaskingTrace(rewritten), rewritten.valueSources(),
                            rewritten.route() == null ? null : LoadLineageRegistry.semanticTableByTable(
                                    rewritten.names(), rewritten.route())),
                    rewritten.lineageAliasTrace(), rewritten.selectSourceTables(), rewritten.concatenations(), window);
        } catch (FederationQueryExecutor.FederationException e) {
            if (e.getKind() == FederationQueryExecutor.FederationException.Kind.EXTRACTION_FAILED) {
                throw columnDeniedOr(statement, s, e,
                        DbSourceFailure.rejectedByDb(e) ? converted(statement, e) : refusalOf(e));
            }
            throw refusalOf(e);
        }
        Load load;
        if (loaded.loaded()) {
            SemanticSqlGateway.Executable shaping = statement.shaping();
            if (shaping.accessApplied()) {
                substrate.lineage().recordAccess(scope, loaded.loadName(), new LoadLineageRegistry.AccessFacts(true,
                        shaping.distortionContexts(), shaping.accessRules()));
            }
            List<String> storedAsCodes = new ArrayList<>();
            if (presented.mapper() != null) {
                presented.mapper().mappedColumnIndices().stream().sorted()
                        .filter(i -> i >= 0 && i < collector.columns().size())
                        .forEach(i -> storedAsCodes.add(collector.columns().get(i).name()));
            }
            load = new Load(loaded.loadName(), columnDescriptors(loaded.columns()), storedAsCodes, loaded.rowCount(),
                    null);
        } else {
            load = new Load(null, null, null, loaded.rowCount(), loaded.refusalReason());
        }
        collector.retypeLabeled(presented.mapper());
        return new Result(statement.resultOf(collector, window.truncated()), load, breakdownOf(statement));
    }

    // 맨 거절은 같은 SQL 의 재시도를 부른다 — 이 DB Source 에서 통과한 가장 가까운 안전 SQL 을 고칠 본보기로 함께 싣는다.
    public static Refusal blocked(QueryGuardGateService.QueryGuardGateDecision decision) {
        // Guard Rule 거절은 속도를 말하지 않는다 — 어긴 규칙과 그 안내만 근거로 싣고, 좁히기·집계 권고와 안전 SQL 본보기는 싣지 않는다.
        if (decision.getRuleViolation() != null) {
            return new Refusal(GUARD_RULE_REFUSED, decision.getErrorMessageText() + " — 실행하지 않았습니다.");
        }
        StringBuilder message = new StringBuilder(decision.getErrorMessageText())
                .append(" — 실행하지 않았습니다. 조건을 좁히거나 집계해 다시 씁니다.");
        List<Neighbor> neighbors = decision.getNeighbors() == null ? List.of() : decision.getNeighbors();
        if (!neighbors.isEmpty()) {
            message.append(" 이 DB Source 에서 통과한 가장 가까운 안전 SQL(nearest_safe_sql)을 본보기로 고칩니다:");
            for (Neighbor n : neighbors) {
                message.append("\n- (score ").append(String.format(Locale.ROOT, "%.3f", n.score())).append(") ")
                        .append(n.safeSql());
            }
        }
        return new Refusal(PREDICTED_TIMEOUT, message.toString());
    }

    private static Refusal unreadAssembly(String sql) {
        String error = "";
        try {
            SqlAst.parseOne(sql, Dialect.of("duckdb"));
        } catch (RuntimeException e) {
            error = ": " + e.getMessage();
        }
        return new Refusal(ASSEMBLY_FAILED, "보관한 결과만 읽는 문장은 DuckDB 문법으로 씁니다. 이 문장은 DuckDB 문법으로 읽지 못해 "
                + "실행하지 않았습니다" + error);
    }

    // 보관한 행은 원본이라 substrate 의 형변환 오류도 가려야 할 값을 싣는다.
    private static Refusal assemblyRefusal(FederationQueryExecutor.FederationException e, boolean touchesMasked) {
        String error = touchesMasked ? e.assemblyErrorWithValues() : null;
        if (error != null) {
            return new Refusal(ASSEMBLY_FAILED, "보관한 결과의 조립이 실패했습니다 (" + error + "). Masking 이 "
                    + "걸린 컬럼을 읽은 결과라 오류 원문은 싣지 않습니다 — 원문에 가려야 할 값이 실릴 수 있습니다. 형변환처럼 값에 "
                    + "따라 실패하는 식을 확인하세요.");
        }
        return refusalOf(e);
    }

    private static Refusal refusalOf(FederationQueryExecutor.FederationException e) {
        if (e.getKind() == FederationQueryExecutor.FederationException.Kind.GATE_BLOCKED
                && e.getGateDecision() != null) {
            return blocked(e.getGateDecision());
        }
        String code = switch (e.getKind()) {
            case ASSEMBLY_FAILED -> ASSEMBLY_FAILED;
            case GATE_BLOCKED -> PREDICTED_TIMEOUT;
            case SCOPE_LIMIT -> SCOPE_LIMIT;
            case EXTRACTION_FAILED -> SQL_EXECUTION_ERROR;
        };
        // 추출 실패는 원인을 잇는다 — 호출자가 그 사슬에서 DB 에 닿지 못한 실패를 가려 SQL 거절로 읽히지 않게 한다.
        return new Refusal(code, e.getMessage(),
                e.getKind() == FederationQueryExecutor.FederationException.Kind.EXTRACTION_FAILED ? e : null);
    }

    // 분석 함수는 일반 사용자에게 가린 열을 인자로 받지 않는다 — 읽는 사람의 역할과 무관하게 일반 사용자의 사전이다.
    private SensitiveMasker.Catalog userCatalog(Statement s) {
        return accessShapingService.shaperForConnection(s.connection(), s.userId())
                .map(AccessShaper::userCatalog)
                .orElse(null);
    }

    private static boolean mentionsFitFunction(String sql) {
        try {
            return AssemblyFunctions.mentions(sql);
        } catch (AssemblyFunctionRefusal e) {
            // 함수 이름 뒤 괄호가 읽히지 않는 호출도 분석 함수 호출이다 — 펼치기가 그 까닭을 돌려준다.
            return true;
        }
    }

    // ── Query Scope 수명 ───────────────────────────────────────────────────

    // 보관본은 보관한 호출의 Access Rule 로 이미 걸러진 행이고 조립은 Access Rule 을 다시 걸지 않는다. Request Attributes 와
    // Universe 는 같은 세션에서도 호출마다 다시 읽히므로, 신원을 이름에 넣어 다른 신원의 호출은 다른 Query Scope 를 연다 —
    // 신원을 따로 적어 두고 어긋나면 비우는 방식은 나란히 도는 보관이 비운 뒤에 내려앉을 수 있다. 앞 신원의 자리는 idle 로 닫힌다.
    private String keptScope(Statement s) {
        return s.queryScope() == null ? null : identityScope(s.queryScope(), s.userId(),
                settingService.universeIdOf(s.userId()), RequestAttributeContext.current());
    }

    // 값은 이름·로그에 남기지 않는다 — 권한값이다.
    static String identityScope(String sessionScope, String userId, Long universeId, RequestAttributes attributes) {
        return sessionScope + ":" + Hashes.sha256Hex(userId + "\n" + universeId + "\n" + attributes.fingerprint(), 16);
    }

    private void touch(String scope) {
        scopeLastUse.put(scope, clock.millis());
    }

    /** 오래 쓰지 않은 Query Scope 를 닫는다 — 보관한 결과와 그 계보가 함께 사라진다. */
    @Scheduled(fixedDelayString = "${quvi.agent-sql.scope-sweep-ms:60000}")
    public void closeIdleScopes() {
        long now = clock.millis();
        scopeLastUse.forEach((scope, lastUse) -> {
            if (now - lastUse > scopeIdleMs && scopeLastUse.remove(scope, lastUse)) {
                substrate.close(scope);
                log.info("[agent-sql] 쓰지 않은 Query Scope 를 닫음 - scope={}", scope);
            }
        });
    }

    // ── 결과 ──────────────────────────────────────────────────────────────

    private static SqlQueryResultDto plain(DbBrowseService.PreviewCollector collector, boolean truncated) {
        return new SqlQueryResultDto(collector.columns(), collector.rows(), truncated, false, List.of(), null,
                List.of());
    }

    private static List<Map<String, Object>> columnDescriptors(List<ColumnHeader> columns) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ColumnHeader c : columns) {
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("name", c.name());
            // 조립 문장은 substrate 방언으로 쓰인다 — 소스 타입 토큰(TIMESTAMP_TZ·LIST·정밀도 없는 DECIMAL)이 아니라
            // 실제 적재된 타입을 보인다.
            col.put("type", TypeConformanceMapper.fromCarrier(c));
            out.add(col);
        }
        return out;
    }

    private static String firstOf(Set<String> names) {
        for (String n : names) {
            if (n != null && !n.isBlank()) {
                return n;
            }
        }
        return null;
    }

    /** 받은 행을 모은다 — 앞의 창이 page 크기로 자른 뒤라 많아야 한 page 다. */
    private static final class Keep implements SqlExecutor.RowBatchHandler {

        private final List<Object[]> rows;

        Keep(List<Object[]> rows) {
            this.rows = rows;
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) {
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            rows.addAll(batch);
        }
    }

    /** {@code offset} 앞 행은 버리고 {@code maxRows} 행까지만 넘긴다 — 그 뒤에 한 행이라도 오면 잘린 것이다. */
    private static final class RowWindow implements SqlExecutor.RowBatchHandler {

        private final SqlExecutor.RowBatchHandler delegate;
        private final long from;
        private final long to;
        private long seen;

        RowWindow(SqlExecutor.RowBatchHandler delegate, int offset, int maxRows) {
            this.delegate = delegate;
            this.from = Math.max(0, offset);
            this.to = from + Math.max(0, maxRows);
        }

        @Override
        public void onHeader(List<ColumnHeader> columns) throws Exception {
            delegate.onHeader(columns);
        }

        @Override
        public void onBatch(List<Object[]> batch) throws Exception {
            long start = seen;
            seen += batch.size();
            int lo = (int) Math.max(0, Math.min(batch.size(), from - start));
            int hi = (int) Math.max(0, Math.min(batch.size(), to - start));
            if (hi > lo) {
                delegate.onBatch(new ArrayList<>(batch.subList(lo, hi)));
            }
        }

        boolean truncated() {
            return seen > to;
        }
    }
}

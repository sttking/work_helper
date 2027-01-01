package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.ExpectedCall;
import com.daquv.quvi.dto.eval.MaskDisplay;
import com.daquv.quvi.dto.eval.ResultPreview;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.EvalComparisonOptions;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.ToolCallStepRecord;
import com.daquv.quvi.dto.eval.TrajectoryExpectation;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbTransport;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.DbRefusalText;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.federation.LoadLineageRegistry;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.queryguard.gate.QueryGuardGateService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sl.manifest.SemanticNames;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.sql.ExecutableSql;
import com.daquv.quvi.service.sql.ExecutionClearance;
import com.daquv.quvi.service.sql.GoldSqlTemplateResolver;
import com.daquv.quvi.service.sql.SemanticSchemaRefusal;
import com.daquv.quvi.service.sql.SemanticSqlGateway;
import com.daquv.quvi.service.sql.SemanticSqlRequest;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.service.sql.access.AccessDenialGrade;
import com.daquv.quvi.service.sql.access.AccessShaper;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.eval.canon.ColumnNotationLookup;
import com.daquv.quvi.service.eval.canon.DeclaredNotation;
import com.daquv.quvi.service.eval.derive.ColumnAdditivityLookup;
import com.daquv.quvi.service.eval.derive.ResultDerivability;
import com.daquv.quvi.service.eval.spill.GradingSpill;
import com.daquv.quvi.service.eval.spill.RetainedRows;
import com.daquv.quvi.service.eval.spill.SpillException;
import com.daquv.quvi.service.eval.spill.SpillScope;
import com.daquv.quvi.service.universe.UniverseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 테스트 단건 비교의 <b>심판</b> — gold 를 돌리고 pred 응답({@link PredResponse})을 축별로 판정한다. LLM 도, Workflow 도,
 * run 중지 키도 부르지 않는다: pred 를 만드는 쪽(구동)은 {@link EvalComparisonService} 이고, 심판이 pred 에 대해 아는 것은
 * 구동이 넘긴 {@code PredResponse} 뿐이다.
 *
 * <p>순서 계약: gold 가 먼저({@link #openGold}) — 못 도는 gold 가 pred 호출을 쓰기 전에 드러나야 하므로 구동이 사이에 pred 를
 * 기다린다. 걸린 시간은 이 클래스가 재지 않고 구동이 넘기는 {@code elapsedMs} 로 찍는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalComparisonJudge {

    private final SqlExecutor sqlExecutor;
    private final ReverseCodeMappingApplier reverseCodeMappingApplier;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final SemanticSqlGateway semanticSqlGateway;
    private final SlVersionService slVersionService;
    private final UniverseService universeService;
    // roll-up 검사의 가산성 조회.
    private final ColumnAdditivityLookup columnAdditivityLookup;
    // 결과 비교 전 Notation 조회.
    private final ColumnNotationLookup columnNotationLookup;
    // gold·pred 행을 디스크로 내리는 채점 범위 — spill 경로가 없는 배포면 범위를 열지 않는다(open() 이 null).
    private final GradingSpill gradingSpill;
    // source 를 걸치는 gold 의 실행기.
    private final FederationSqlRunner goldFederation;
    // Trajectory 인자 술어가 semantic·physical 이름을 접는 사전의 출처.
    private final SemanticService semanticService;
    // 한 DB Source 에서 도는 gold 의 Query Guard — 비면 Query Guard 가 없는 배포다(quvi.query-guard.enabled).
    // 나뉜 gold 의 조각은 federation 추출 관문이 판정한다.
    private final ObjectProvider<QueryGuardGateService> queryGuardGate;

    public static final String NO_SOURCE_FOR_MODELLESS_GOLD = "Gold SQL 을 실행할 수 없습니다: 읽는 테이블이 이 Universe 의 Semantic Layer 에"
            + " 하나도 없어 돌릴 DB Source 를 정할 수 없습니다 — DB Source 가 여럿이면 Semantic Layer 에 있는 테이블을 읽어야 합니다.";

    public static final String GOLD_FAILED_PREFIX = "Gold 실행 실패 — 채점하지 않음: ";

    /**
     * 같은 실행 관문을 지나는 두 문장 — 사람이 쓴 Gold 와 밖의 agent 가 낸 답. 둘을 한 관문으로 돌려야 두 결과가 같은 값 공간에 선다.
     * 갈리는 것은 거절 문구뿐이다: Gold 의 거절은 그것을 고칠 사람에게, 답의 거절은 그 SQL 을 다시 쓸 agent 에게 간다.
     */
    enum Side {
        GOLD("Gold SQL 을 실행할 수 없습니다: ", "Gold"),
        SUBMITTED("The submitted SQL did not run: ", "Submitted SQL");

        private final String refusalPrefix;
        private final String fragmentLabel;

        Side(String refusalPrefix, String fragmentLabel) {
            this.refusalPrefix = refusalPrefix;
            this.fragmentLabel = fragmentLabel;
        }
    }

    private static final long DEFAULT_RLS_SHAPE_TIMEOUT_MS = 60_000L;
    private static final int DEFAULT_DETAIL_MAX_ROWS = 200;
    // gold 를 cursor 로 흘려 받을 때의 batch 행 수(= fetch 힌트).
    private static final int GOLD_STREAM_BATCH = 1000;

    // 채점이 끝난 결과에 남기는 앞 행 수 — 결과표 저장(EvalRunService)이 같은 키로 자른다. 그보다 뒤는 채점 범위와
    // 함께 사라진다.
    @Value("${app.eval.detail-max-rows:200}")
    private int detailMaxRows;

    // gold 권한 셰이핑(applyAccessRules) 블로킹 수령의 hard timeout — 실패 시 원본 gold 로 안전 degrade.
    @Value("${quvi.eval.access-shape-timeout-ms:${quvi.test.access-shape-timeout-ms:${quvi.eval.rls-shape-timeout-ms:${quvi.test.rls-shape-timeout-ms:60000}}}}")
    private long accessShapeTimeoutMs;

    private long accessShapeTimeoutMs() {
        return accessShapeTimeoutMs > 0 ? accessShapeTimeoutMs : DEFAULT_RLS_SHAPE_TIMEOUT_MS;
    }

    private int retainedHeadRows() {
        return detailMaxRows > 0 ? detailMaxRows : DEFAULT_DETAIL_MAX_ROWS;
    }

    /**
     * gold 를 셰이핑·실행한다 — 호출자는 닫는다. 실행 좌표·DB Source 를 못 정하거나 gold 가 못 돌면 던진다.
     *
     * @param goldWorkflowId gold 의 셰이핑·실행에 싣는 workflowId. pred 의 것과 같아도 되고 throwaway 여도 된다
     */
    GoldRun openGold(EvalCase test, GoldSqlTemplateResolver.Resolved gold, Long goldSourceId,
                     EvalComparisonOptions options, String userId, String goldWorkflowId) {
        DbSource dbConnection = resolveDbConnection(test, goldSourceId);
        return executeGold(gold, dbConnection, goldSourceId != null, test.getUniverseId(), options, userId,
                goldWorkflowId);
    }

    /**
     * gold 와 pred 응답으로 SQL 기대 턴의 Result·Time·Trajectory 를 판정한다 — 대체 gold 는 {@link #applyAltGoldRetry}.
     *
     * @param workflowId 결과가 가리킬 pred workflowId
     * @param elapsedMs  결과의 {@code executionTimeMs} 를 찍는 시계 — 이 판정 안에서 재지 않는다
     */
    EvalComparisonResult judge(EvalCase test, EvalComparisonOptions options, String userId, GoldRun goldRun,
                               String goldSql, String workflowId, LongSupplier elapsedMs,
                               TrajectoryExpectation expectation, PredResponse response) {
        return evaluateAfterNl2sqlResponse(test, options, response, goldRun, goldSql, workflowId, elapsedMs,
                expectation, userId);
    }

    /**
     * 결과에 실을 pred SQL — <b>agent 가 작성한 원문</b>. 실행문은 싣지 않는다: 원문 + {@code rewrites} 로
     * 되돌려지기 때문이다. 성공한 데이터 SQL 이 없으면 마지막으로 시도한 데이터 SQL 을 실어 무엇이 실패했는지 보인다.
     */
    private static String predSqlOf(PredResponse response) {
        PredResponse.Sql item = response.scored() != null ? response.scored() : response.lastAttempt();
        if (item == null) return null;
        String authored = item.generatedSql();
        return (authored != null && !authored.isBlank()) ? authored : item.executableSql();
    }

    private static List<ExecutionRewrite> predRewritesOf(PredResponse response) {
        PredResponse.Sql item = response.scored();
        return item == null ? null : item.rewrites();
    }

    /**
     * pred 의 실행문 — 이름 해석을 마친, 권한 셰이핑 <b>전</b> 본문. 셰이핑본은 화면에 내지 않고(셰이핑본을
     * DB 도구에 붙이면 술어가 두 벌 겹친다) 이 문장이 DB 도구에서 그대로 돌릴 수 있는 형태다. 채점 대상 항목이 없으면
     * (성공한 데이터 SQL 이 없다) null: 컴파일에 실패한 마지막 시도의 원문은 {@link #predSqlOf} 로 보이고 이 자리는 비운다.
     * 채점 항목이 조립 문장(federation assembly)이어도 null — 적재 이름을 읽어 DB 도구에 붙일 한 문장이 없다(조각으로 돈
     * gold 와 같다).
     */
    private static String predUnshapedSqlOf(PredResponse response) {
        PredResponse.Sql item = response.scored();
        if (item == null || item.dependent()) {
            return null;
        }
        String unshaped = item.unshapedSql();
        return unshaped != null && !unshaped.isBlank() ? unshaped : null;
    }

    /**
     * 결과 비교기가 모양을 읽을 pred 문장 — 이름 해석을 마친 것(셰이핑 전). 원문은 Semantic Layer
     * 이름으로 쓰이고 gold 는 물리 이름으로 쓰이기도 하므로, 원문으로 읽으면 같은 테이블·조건이 다른 글자가 되어
     * 피벗·라벨 짝짓기·roll-up 의 기반 행 집합 비교가 전부 어긋난다. 없으면 원문으로 떨어진다.
     */
    private static String predShapeSqlOf(PredResponse response) {
        PredResponse.Sql item = response.scored();
        String unshaped = item == null ? null : item.unshapedSql();
        return unshaped != null && !unshaped.isBlank() ? unshaped : predSqlOf(response);
    }

    private SqlResult predResultOf(PredResponse response) {
        PredResponse.Sql item = response.scored();
        if (item == null) return null;
        // 소스가 앞 행만 준 pred 를 전체로 비교하면 행 수에서 갈린 판정이 오류 없이 틀린다 — 자른 gold 와
        // 같이 거부한다. 힙에 든 행이어도 받은 만큼일 뿐이다.
        if (item.more() || (item.carrier() != null && item.carrier().sourceTruncated())) {
            throw SqlExecutor.sourceCutRefusal();
        }
        return item.carrier();
    }

    // DB 거부 원문은 stack(cause 의 메시지를 함께 찍는다)에도 싣지 않는다 — 원문은 케이스와 함께 암호화되는 결과의 실패 사유에만 간다.
    static String loggableReason(Throwable e) {
        String refusal = DbRefusalText.loggableShape(e);
        return refusal != null ? refusal : e.getMessage();
    }

    /**
     * gold 한 벌의 실행 결과 + 표시용 치환 내역(날짜 토큰 · SL 전개 · RLS 주입 세 층).
     *
     * @param dialect gold 가 실행된 소스의 방언 토큰 — 비교기가 gold·pred SQL 을 읽을 때 쓴다. 모르면 null
     * @param touchedSensitive gold 문장이 민감 컬럼에 닿았는가 — 결과 at-rest 암호화 판정의 gold 쪽 절반
     * @param operatorPlan gold 표를 운영자에게 낼 때의 컬럼 판정. gold 는 nl2sql turn 이 아니라 결과 저장분이
     *                     없으므로 실행한 자리에서 굳혀 둔다
     * @param userPlan     일반 사용자에게 낼 때의 것 — {@code operatorPlan} 을 포함한다
     * @param resolvedSql  이름 해석을 마친 gold 문장(셰이핑 전). 결과 비교기가 <b>모양을 읽는 문장</b>이다 —
     *                     원문은 표시용으로만 싣는다. 단일 source gold 는 {@code unshapedSql} 과 같은 문장이다 — `*` 를
     *                     펴기 전 문장으로 읽으면 같은 SQL 이 pred 쪽과 다른 모양이 된다(CTE 본문이 달라 보인다)
     * @param unshapedSql  화면의 실행문 — 단일 source gold 는 pred 와 같은 단계(`*` 를 편 셰이핑 직전 본문)다. 조각으로 나뉘어 돈 gold 는 DB 도구에
     *                     붙일 한 문장이 없어(조립 문장은 적재 이름을 읽는다) null 이다
     * @param assembled    조각으로 나뉘어 돈 gold 인가 — {@code resolvedSql} 는 조립 문장이라 조각(집계일 수 있다)이 적재 이름의
     *                     표로 보여, 그 문장에서는 저장된 컬럼을 가려낼 수 없다
     * @param scope        gold 행과 그 gold 로 채점하는 pred 행·비교의 임시 행이 사는 범위. 닫으면 그 행을 더 읽지
     *                     못하므로 결과는 그 전에 {@link #retain} 한다. null 이면 행은 힙 목록이다
     * @param failure      gold 가 실행되지 못한 사유. null 이 아니면 행이 없고 채점하지 않는다
     * @param startConnection gold 를 돌린 출발 연결 — 대체 gold 가 같은 곳에서 출발한다. 못 돈 gold 는 null
     */
    record GoldRun(SqlResult result, List<ExecutionRewrite> rewrites, String dialect, String resolvedSql,
                   String unshapedSql, boolean touchedSensitive, Map<Integer, MaskFormat> operatorPlan,
                   Map<Integer, MaskFormat> userPlan, boolean assembled, SpillScope scope,
                   String failure, DbSource startConnection) implements AutoCloseable {
        static GoldRun failed(String failure, List<ExecutionRewrite> rewrites) {
            return new GoldRun(null, rewrites, null, null, null, false, Map.of(), Map.of(), false, null, failure, null);
        }

        @Override
        public void close() {
            if (scope != null) scope.close();
        }
    }

    /**
     * 날짜 토큰 치환본을 받아 실행까지 한 번에 — primary/alt 가 동일 경로를 쓰게 하는 헬퍼.
     * 아래 4단계 순서는 <b>pred 경로와 대칭</b>이라 gold/alt 어느 쪽이든 pred 와 같은 값 공간에서
     * 비교된다. 한 단계라도 빼거나 순서를 바꾸면 그 대칭이 깨진다.
     *
     * <p>반환 치환 내역은 <b>표시 전용</b>이다 — 화면·quvibot 이 "무엇이 무엇으로 바뀌어 실행됐나"를
     * 되돌려 읽는 유일한 경로이며(그 전엔 서버 로그뿐이었다), 판정에는 관여하지 않는다.
     *
     * <p>세 층이 한 목록에 합쳐진다 — 날짜 토큰·SL 전개는 원문에 앵커가 있는 <i>치환</i>이고
     * RLS 는 앵커가 없는 <i>주입</i>이다. 소비자는 {@code from} 유무로 갈라 표시한다
     * ({@link ExecutionRewrite} 계약).
     */
    private GoldRun executeGold(GoldSqlTemplateResolver.Resolved gold, DbSource dbConnection,
            boolean storedCoordinate, Long universeId, EvalComparisonOptions options, String userId, String workflowId) {
        return executeSide(Side.GOLD, gold, dbConnection, storedCoordinate, universeId, options, userId, workflowId);
    }

    /**
     * 밖의 agent 가 낸 SQL 을 Gold 와 같은 관문으로 돌린다 — 이름 해소·Access Rule 셰이핑·읽기 전용 판정·Query Guard·채점 범위·
     * 역 Code Mapping·Masking 판정이 Gold 와 한 경로다. 호출자는 닫는다. 돌지 못하면 그 사유(agent 에게 가는 영어 문장)로 던진다.
     *
     * @param startConnection Gold 가 출발한 연결 — 답도 같은 곳에서 출발한다
     */
    GoldRun openSubmitted(EvalCase test, String sql, DbSource startConnection, boolean storedCoordinate,
                          EvalComparisonOptions options, String userId, String workflowId) {
        DbSource start = startConnection != null ? startConnection : resolveDbConnection(test, null);
        return executeSide(Side.SUBMITTED, new GoldSqlTemplateResolver.Resolved(sql, List.of()), start,
                storedCoordinate, test.getUniverseId(), options, userId, workflowId);
    }

    private GoldRun executeSide(Side side, GoldSqlTemplateResolver.Resolved gold, DbSource dbConnection,
            boolean storedCoordinate, Long universeId, EvalComparisonOptions options, String userId, String workflowId) {
        // 나누기를 먼저 본다 — 조각마다 방언이 달라 문장 전체를 한 방언으로 읽는 첫 파싱이 이미 막힐 수 있다. 한 source 로
        // 끝나는 gold 는 비어서 돌아오므로 그 경로는 그대로다.
        Long versionId = resolveCodeMappingVersionId(options.getVersionId(), universeId);
        Optional<FederationSqlRunner.Prepared> split = Optional.empty();
        String splitProblem = null;
        try {
            split = goldFederation.prepare(gold.sql(), versionId);
        } catch (IllegalArgumentException e) {
            splitProblem = e.getMessage();
        }
        if (split.isPresent()) {
            return executeSplitGold(side, split.get(), gold.rewrites(), versionId, universeId, options, userId,
                    workflowId, dbConnection);
        }
        SemanticSqlRequest request = goldRequest(gold.sql(), options, universeId, dbConnection,
                userId, workflowId);
        SemanticSqlGateway.Rewritten rewritten = semanticSqlGateway.rewrite(request);
        if (rewritten.rejected()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    side.refusalPrefix + rewritten.rejectReason()
                            + (splitProblem != null && rewritten.route() != null && rewritten.route().rejected()
                                    ? " — 나눌 수 없습니다: " + splitProblem : ""));
        }
        // 좌표 없이 semantic table 을 하나도 안 읽는 gold 는 Universe 의 DB 소스가 하나일 때만 그 소스에서 돈다 — 여럿이면 출발
        // 연결(첫 소스)을 고르지 않고 거절한다. 수집 쿼리(StatementSourcePlanner)와 같은 판정이다.
        if (!storedCoordinate && rewritten.route() != null && !rewritten.route().resolved()
                && universeService.holdsSeveralDbSources(universeId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, side == Side.GOLD ? NO_SOURCE_FOR_MODELLESS_GOLD
                    : side.refusalPrefix + "it reads no table of this Universe's Semantic Layer, and the Universe has "
                            + "several DB Sources, so there is no one to run it on.");
        }
        SemanticSqlGateway.Executable executable = semanticSqlGateway.toExecutable(rewritten, request);
        if (executable.rejected()) {
            // 거부를 원본 실행으로 떨어뜨리지 않는다 — 그러면 pred 는 규칙 안에서, gold 는 규칙 밖에서
            // 계산된 결과로 비교된다(같은 값이 나올 리 없고, 나오면 그것이 더 나쁜 신호다).
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    side.refusalPrefix + rejectReason(side, executable));
        }
        DbSource runOn = rewritten.target() != null && rewritten.target().connection() != null
                ? rewritten.target().connection() : dbConnection;
        // 사람이 쓴 gold 도 고객 DB 로 나가므로 그 DB Source 의 Query Guard 판정을 받는다 — 판정 대상은 실제로 돌
        // runOn 이다. 막힌 gold 는 실행 실패와 같은 자리(gold 실패 → 채점하지 않음)로 간다.
        QueryGuardGateService.Admission admission = QueryGuardGateService.admit(queryGuardGate.getIfAvailable(),
                executable.sql(), runOn, userId, workflowId, QueryGuardGateService.Stage.BLOCK);
        if (admission.blocked()) {
            log.info("Query Guard gate BLOCK (Gold SQL): workflowId={}, reason={}", workflowId,
                    admission.decision().getErrorMessageText());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    side.refusalPrefix + admission.decision().getErrorMessageText());
        }
        SpillScope scope = gradingSpill.open();
        try {
            // 역매핑에 넘기는 trace 는 셰이핑 <b>전</b> analyze 의 것이다 — 셰이핑은 FROM 의 source 만
            // 다시 쓰고(인라인 뷰는 SELECT *) SELECT 투영은 그대로 두므로 별칭 대응은 변하지 않는다.
            // 소스가 앞 행만 돌려준 gold 와 견주면 판정이 오류 없이 틀린다 — gold 실패(채점하지 않음)로 보낸다. 그 거부가
            // 시간 안에서 던져지므로 소스가 자른 gold 는 실측을 남기지 않는다(시간 초과가 아닌 실패다).
            // 역매핑은 시간 밖에서 한다 — 안에 두면 남는 시간에 quvi-data 의 후처리가 섞이고, 그 후처리의 시간 초과(quvi DB 조회)가
            // 고객 DB 문장의 시간 초과로 남는다. 스트리밍 경로는 batch 마다 역매핑하므로 떼어 낼 수 없다.
            SqlResult executed = admission.run(clearance -> scope == null
                    ? SqlExecutor.requireWhole(sqlExecutor.execute(executable.sql(), runOn, workflowId, userId,
                            clearance))
                    : streamGold(executable.sql(), runOn, workflowId, userId, scope, rewritten.selectAliasTrace(),
                            rewritten.concatenations(), options, universeId, clearance));
            SqlResult mapped = scope == null
                    ? applyGoldReverseCodeMapping(executed, rewritten.selectAliasTrace(), rewritten.concatenations(),
                            options, universeId, userId)
                    : executed;
            List<ExecutionRewrite> rewrites = new ArrayList<>(gold.rewrites());
            rewrites.addAll(executable.rewrites());
            AccessShaper shaper = rewritten.target() == null ? null : rewritten.target().accessShaper();
            // 대화와 같은 판정 — 문장이 짚지 않아도 결과 머리(실제 표의 SELECT *)가 드러낸 Hide from everyone 컬럼은 닿은 것이다.
            // 문장만 보면 채점 화면은 그 컬럼을 가리는데 결과는 평문으로 적힌다.
            boolean touched = goldTouchesSensitive(rewritten)
                    || !goldPlan(shaper == null ? null : shaper.sensitiveCatalog(), rewritten, mapped).isEmpty();
            return new GoldRun(mapped, rewrites, dialectOf(runOn), executable.unshapedSql(), executable.unshapedSql(),
                    touched,
                    goldPlan(shaper == null ? null : shaper.operatorCatalog(), rewritten, mapped),
                    goldPlan(shaper == null ? null : shaper.userCatalog(), rewritten, mapped), false, scope, null,
                    dbConnection);
        } catch (RuntimeException e) {
            if (scope != null) scope.close();
            throw withoutMaskedValues(FederationQueryExecutor.touchesMasked(rewritten), e, e);
        }
    }

    // 돌지 못한 문장은 결과 행이 없어 채점 화면·도구 결과의 값 치환이 걸리지 않는다 — Masking 이 걸린 컬럼을 짚었으면 DB 원문을
    // 사유에 싣지 않는다. 사유는 한 벌로 저장돼 운영자와 일반 사용자가 함께 읽으므로 가장 센 쪽(일반 사용자)으로 본다.
    private static RuntimeException withoutMaskedValues(boolean touchesMasked, Throwable refusal,
            RuntimeException error) {
        BusinessException withheld = touchesMasked ? AccessDenialGrade.withoutMaskedValues(refusal) : null;
        return withheld != null ? withheld : error;
    }

    /** @param dateRewrites 날짜 토큰을 채운 내역 — 단일 source 경로처럼 조각이 낸 내역 앞에 붙인다 */
    private GoldRun executeSplitGold(Side side, FederationSqlRunner.Prepared prepared,
            List<ExecutionRewrite> dateRewrites, Long versionId, Long universeId, EvalComparisonOptions options,
            String userId, String workflowId, DbSource startConnection) {
        MaskingReach reach = new MaskingReach();
        FederationSqlRunner.FragmentGate gate = (sql, connection) ->
                goldFragmentGate(side, sql, connection, options, universeId, userId, workflowId, reach);
        // 채점 범위가 있으면 조립 결과를 batch 마다 범위로 흘려 힙에 모으지 않는다(FED-I11.3, SE-I5) — pred 행·정규화·비교도
        // 힙 한도를 따른다. 범위가 없는 배포 모양만 모은다.
        SpillScope scope = gradingSpill.open();
        SqlResult result;
        List<ExecutionRewrite> fragmentRewrites;
        boolean touchedSensitive;
        String assemblySql;
        try {
            if (scope == null) {
                FederationSqlRunner.Run run = goldFederation.run(prepared, versionId, userId, workflowId,
                        side.fragmentLabel,
                        gate, true);
                result = retypeCodeMappedColumnsToVarchar(run.result(), run.mappedColumns());
                fragmentRewrites = run.rewrites();
                touchedSensitive = run.touchedSensitive();
                assemblySql = run.assemblySql();
            } else {
                GoldSink sink = new GoldSink(scope.newRows(), () -> null);
                // 채점은 절별 분해를 읽지 않는다 — 쓴 문장을 빼고 넘겨, 분해를 위한 분석을 한 번 더 하지 않는다.
                FederationSqlRunner.Streamed streamed = goldFederation.runStreaming(
                        new FederationSqlRunner.Prepared(prepared.plan(), prepared.sourceOf()), versionId, userId,
                        workflowId, side.fragmentLabel, gate, sink);
                result = new SqlResult(streamed.columns(), sink.rows());
                fragmentRewrites = streamed.rewrites();
                touchedSensitive = streamed.touchedSensitive();
                assemblySql = streamed.assemblySql();
            }
        } catch (RuntimeException e) {
            if (scope != null) scope.close();
            throw withoutMaskedValues(reach.operator || reach.user,
                    e instanceof FederationSqlRunner.ExtractionRefused refused ? refused.failure() : e, e);
        }
        // 조합 문장은 적재 이름만 짚으므로 조각이 읽은 컬럼은 조각마다 나간 문장과 함께 본다 — 대화·보고서와 같은 본문이다.
        if (reach.shaper != null) {
            String scanned = FederationSqlRunner.maskingScanText(reach.pieces, assemblySql);
            reach.operator |= splitGoldTouches(reach.shaper.operatorCatalog(), scanned, result);
            reach.user |= splitGoldTouches(reach.shaper.userCatalog(), scanned, result);
            touchedSensitive |= splitGoldTouches(reach.shaper.sensitiveCatalog(), scanned, result);
        }
        // 조립한 표의 컬럼은 조각의 계보로 되짚지 않는다 — 조각 하나라도 Masking 이 걸린 컬럼을 짚었으면 그 보는 이에게는
        // 전 컬럼을 가린다(되짚지 못한 것은 가린다). 일반 사용자 판정은 운영자 판정을 포함한다.
        Map<Integer, MaskFormat> operatorPlan = reach.operator ? maskAll(result) : Map.of();
        Map<Integer, MaskFormat> userPlan = reach.operator || reach.user ? maskAll(result) : Map.of();
        List<ExecutionRewrite> rewrites = new ArrayList<>(dateRewrites);
        rewrites.addAll(fragmentRewrites);
        return new GoldRun(result, rewrites, "duckdb", assemblySql, null, touchedSensitive,
                operatorPlan, userPlan, true, scope, null, startConnection);
    }

    // 단일 source gold 처럼 결과 머리도 본다 — 조각이 실제 표를 SELECT * 로 읽으면 어느 문장에도 그 컬럼 이름이 없다. 되짚기는 넘기지
    // 않는다: 별칭을 붙인 컬럼은 원본 이름이 문장에 적혀 앞 판정이 잡고, * 로 온 컬럼은 머리의 이름이 원본 이름이다.
    private static boolean splitGoldTouches(SensitiveMasker.Catalog catalog, String scanned, SqlResult result) {
        if (SensitiveMasker.touchesSensitive(catalog, scanned, null)) return true;
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog, scanned, null);
        return masker != null && result != null && !masker.columnPlan(result.columns()).isEmpty();
    }

    // semantic schema 밖 거부의 사유는 agent 가 문장을 고쳐 쓰라는 영어 지시다 — gold 는 사람이 고치므로 무엇이 Semantic Layer
    // 에 없는지와 고칠 곳을 말한다. 숨긴 column 과 오타는 여기서도 한 문구다.
    private static String rejectReason(Side side, SemanticSqlGateway.Executable executable) {
        return side == Side.GOLD ? goldRejectReason(executable) : executable.rejectReason();
    }

    private static String goldRejectReason(SemanticSqlGateway.Executable executable) {
        SemanticSchemaRefusal refusal = executable.semanticSchemaRefusal();
        if (refusal == null || executable.compileError() != null) {
            return executable.rejectReason();
        }
        String names = refusal.names().stream().map(name -> "'" + name + "'").collect(Collectors.joining(", "));
        return SemanticSchemaRefusal.UNKNOWN_TABLE.equals(refusal.code())
                ? "Semantic Layer 에 없는 table 을 읽습니다(" + names + ") — 그 Physical Table 을 Import Tables from DB 로"
                        + " Semantic Layer 에 올리거나, Gold SQL 이 Semantic Table 만 읽게 고치세요."
                : "읽는 Semantic Table 의 INCLUDED Semantic Column 이 아닌 column 을 씁니다(" + names + ") — 그 column 을"
                        + " Semantic Layer 에서 INCLUDED 로 두거나, Gold SQL 이 INCLUDED Semantic Column 만 쓰게 고치세요.";
    }

    /** 나뉜 gold 의 조각들이 보는 이별 Masking 컬럼을 짚었는가. 조각은 차례로 관문을 지난다. */
    private static final class MaskingReach {
        boolean operator;
        boolean user;
        final List<String> pieces = new ArrayList<>();
        AccessShaper shaper;
    }

    private static Map<Integer, MaskFormat> maskAll(SqlResult result) {
        Map<Integer, MaskFormat> all = new LinkedHashMap<>();
        for (int c = 0; c < (result == null || result.columns() == null ? 0 : result.columns().size()); c++) {
            all.put(c, MaskFormat.FULL);
        }
        return all;
    }

    /** 조각 하나도 단일 source gold 와 같은 관문(SL resolve · 권한 셰이핑)을 지난다. */
    private FederationSqlRunner.Gated goldFragmentGate(Side side, String sql, DbSource start,
            EvalComparisonOptions options, Long universeId, String userId, String workflowId, MaskingReach reach) {
        SemanticSqlRequest request = goldRequest(sql, options, universeId, start, userId, workflowId);
        SemanticSqlGateway.Rewritten rewritten = semanticSqlGateway.rewrite(request);
        if (rewritten.rejected()) {
            throw new FederationSqlRunner.Refused(rewritten.rejectReason());
        }
        SemanticSqlGateway.Executable executable = semanticSqlGateway.toExecutable(rewritten, request);
        if (executable.rejected()) {
            throw new FederationSqlRunner.Refused(rejectReason(side, executable));
        }
        DbSource runOn = rewritten.target() != null && rewritten.target().connection() != null
                ? rewritten.target().connection() : start;
        String semanticTableName = rewritten.route().semanticTableNames().isEmpty() ? null : rewritten.route().semanticTableNames().get(0);
        AccessShaper shaper = rewritten.target() == null ? null : rewritten.target().accessShaper();
        reach.pieces.add(executable.sql().sql());
        if (shaper != null) {
            if (reach.shaper == null) reach.shaper = shaper;
            reach.operator |= SensitiveMasker.touchesSensitive(shaper.operatorCatalog(), rewritten.sql(),
                    rewritten.selectAliasTrace());
            reach.user |= SensitiveMasker.touchesSensitive(shaper.userCatalog(), rewritten.sql(),
                    rewritten.selectAliasTrace());
        }
        return new FederationSqlRunner.Gated(executable.sql(), runOn, semanticTableName,
                LoadLineageRegistry.semanticTableByTable(rewritten.names(), rewritten.route()),
                rewritten.lineageAliasTrace(), rewritten.selectSourceTables(), rewritten.concatenations(),
                executable.rewrites(), goldTouchesSensitive(rewritten));
    }

    /**
     * gold 를 채점 범위로 흘려 받는다 — 나눠 읽는 transport(JDBC cursor·BigQuery page)는 흘려 받고, PROXY 는
     * gateway 가 모은 결과를 옮겨 담는다. 역매핑은 {@link #applyGoldReverseCodeMapping} 과 같은 사전을 batch 마다 건다(빈 결과면 사전을 찾지 않는
     * 것도 같다).
     */
    private SqlResult streamGold(ExecutableSql sql, DbSource runOn, String workflowId, String userId,
            SpillScope scope, Map<String, String> selectAliasTrace, SelectAliasTrace.Concatenations concatenations,
            EvalComparisonOptions options, Long universeId, ExecutionClearance clearance) {
        GoldSink sink = new GoldSink(scope.newRows(), () -> reverseCodeMappingApplier == null ? null
                : reverseCodeMappingApplier.newBatchMapper(userId,
                        resolveCodeMappingVersionId(options.getVersionId(), universeId),
                        new ReverseCodeMappingApplier.Evidence(selectAliasTrace, concatenations, null)));
        if (runOn.supports(DbTransport.Operation.STREAM)) {
            if (sqlExecutor.executeStreaming(sql, runOn, workflowId, userId, GOLD_STREAM_BATCH, sink, clearance)) {
                throw SqlExecutor.sourceCutRefusal();
            }
        } else {
            sink.accept(SqlExecutor.requireWhole(sqlExecutor.execute(sql, runOn, workflowId, userId, clearance)));
        }
        return sink.result();
    }

    private static final class GoldSink implements SqlExecutor.RowBatchHandler {
        private final List<Object[]> rows;
        private final Supplier<ReverseCodeMappingApplier.BatchMapper> mapperOf;
        private List<ColumnHeader> columns = List.of();
        private ReverseCodeMappingApplier.BatchMapper mapper;
        private boolean mapperResolved;

        GoldSink(List<Object[]> rows, Supplier<ReverseCodeMappingApplier.BatchMapper> mapperOf) {
            this.rows = rows;
            this.mapperOf = mapperOf;
        }

        @Override
        public void onHeader(List<ColumnHeader> header) {
            columns = header == null ? List.of() : header;
        }

        @Override
        public void onBatch(List<Object[]> batch) {
            if (batch == null || batch.isEmpty()) return;
            if (!mapperResolved) {
                mapper = mapperOf.get();
                mapperResolved = true;
            }
            if (mapper != null) mapper.apply(columns, batch);
            for (Object[] row : batch) rows.add(row);
        }

        List<Object[]> rows() {
            return rows;
        }

        void accept(SqlResult result) {
            if (result == null) return;
            onHeader(result.columns());
            onBatch(result.rows());
        }

        SqlResult result() {
            return retypeCodeMappedColumnsToVarchar(new SqlResult(columns, rows),
                    mapper == null ? Set.of() : mapper.mappedColumnIndices());
        }
    }

    private static Map<Integer, MaskFormat> goldPlan(SensitiveMasker.Catalog catalog,
            SemanticSqlGateway.Rewritten rewritten, SqlResult result) {
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(
                catalog, rewritten.sql(), rewritten.maskingAliasTrace());
        return masker == null || result == null ? Map.of() : masker.columnPlan(result.columns());
    }

    /**
     * gold 문장이 민감 컬럼에 닿았는가 — chat 결과를 at-rest 암호화하는 것과 같은 판정("문장이 민감 컬럼에
     * 닿았는가")을 gold 에도 건다. gold 는 nl2sql turn 이 아니라 Masking 기록이 없으므로 여기서 직접 본다.
     * 사전은 셰이핑이 보는 것과 같은 manifest 에서 읽는다(version 이 갈리면 모르는 채로 평문을 적는다).
     */
    static boolean goldTouchesSensitive(SemanticSqlGateway.Rewritten rewritten) {
        AccessShaper shaper = rewritten.target() == null ? null : rewritten.target().accessShaper();
        if (shaper == null) {
            return false;
        }
        return SensitiveMasker.touchesSensitive(shaper.sensitiveCatalog(), rewritten.sql(),
                rewritten.selectAliasTrace());
    }

    /**
     * 결과 at-rest 암호화 판정 — gold·pred 어느 쪽이든 민감 컬럼에 닿았으면 at-rest 암호화. pred 쪽은 응답이 실은 봉인 판정을 따른다.
     */
    EvalComparisonResult markSensitive(EvalComparisonResult r, GoldRun goldRun, PredResponse response) {
        if (r != null) {
            PredResponse.Sql pred = response.scored();
            r.setSensitiveTouched(r.isSensitiveTouched()
                    || (goldRun != null && goldRun.touchedSensitive())
                    || response.sealed());
            r.setOperatorMask(maskDisplay(r, goldRun == null ? null : goldRun.operatorPlan(),
                    pred == null ? Map.of() : response.operatorPlan()));
            r.setUserMask(maskDisplay(r, goldRun == null ? null : goldRun.userPlan(),
                    pred == null ? Map.of() : response.userPlan()));
        }
        return r;
    }

    /**
     * 채점 화면이 이 결과를 사람에게 낼 때의 Masking 재료. pred 쪽 판정은 응답이 실은 표시 계획을
     * 따른다 — chat 결과 페이지와 같은 표가 채점 화면에서 다르게 가려지면 한쪽이 새는 것이다.
     */
    static MaskDisplay maskDisplay(EvalComparisonResult r, Map<Integer, MaskFormat> goldPlan,
            Map<Integer, MaskFormat> predPlan) {
        // 불일치 사유는 값을 잘라 적거나 숫자를 다시 적는다 — 그 꼴도 재료에 넣어야 화면 치환에 걸린다.
        Map<String, String> values = new LinkedHashMap<>(SensitiveMasker.valuesUnderPlan(
                r.getGoldResult(), goldPlan, SqlResultEvaluator::writtenInReason));
        SensitiveMasker.valuesUnderPlan(r.getPredResult(), predPlan, SqlResultEvaluator::writtenInReason)
                .forEach(values::putIfAbsent);
        collectRewritten(values, r.getEvalResult(), goldPlan, predPlan);
        MaskDisplay display = new MaskDisplay(goldPlan, predPlan, values);
        return display.isEmpty() ? null : display;
    }

    // 사유는 비교가 견준 값을 적는다 — Notation 을 뺀 값·roll-up 한 값·이름으로 바꾼 코드값은 두 표 어디에도 없다. 그런 값은
    // 전부 가린다: 자리로 가리는 Masking Format 을 구분자가 빠진 값에 걸면 표가 가린 글자가 드러난다.
    private static void collectRewritten(Map<String, String> values, SqlEvalResult eval,
            Map<Integer, MaskFormat> goldPlan, Map<Integer, MaskFormat> predPlan) {
        if (eval == null) return;
        for (SqlEvalResult.QuotedCell cell : eval.getQuotedCells()) {
            if (!anyMasked(cell.goldColumns(), goldPlan) && !anyMasked(cell.predColumns(), predPlan)) continue;
            String original = String.valueOf(cell.value());
            values.putIfAbsent(original, MaskFormat.FULL.apply(original));
            String written = SqlResultEvaluator.writtenInReason(cell.value());
            if (written != null) values.putIfAbsent(written, MaskFormat.FULL.apply(written));
        }
    }

    private static boolean anyMasked(Set<Integer> columns, Map<Integer, MaskFormat> plan) {
        return plan != null && columns.stream().anyMatch(plan::containsKey);
    }

    /**
     * gold 실행 요청 — pred({@code ExecuteSqlHandler})와 <b>같은 관문</b>을 지나게 한다. 한 층이라도
     * 갈리면 gold 와 pred 가 다른 값 공간에서 비교된다.
     *
     * <p><b>gold 는 쓴 이름 그대로 보관되고, 이름은 pred 와 같은 이름 해소로 실행 때 풀린다.</b> 물리 이름은
     * manifest 의 물리 별칭을 통해 자기 자신으로 풀린다. 그 성질은 <b>공짜가 아니라</b> semantic table 의 논리
     * 이름이 다른 semantic table 의 물리 테이블명을 가릴 수 없다는 규칙
     * ({@code SemanticIdentityHelper#findTableNameShadowConflict})이 떠받친다 — 그 규칙이 없으면 물리 이름으로 쓴
     * gold 가 조용히 다른 semantic table 로 풀린다.
     *
     * <p><b>함정</b>: 이름 해소를 끄면 semantic 이름으로 쓴 gold 가 실행 불가가 된다. gold 와 pred 가 같은 값
     * 공간에서 비교되려면 둘 다 같은 해소를 타야 한다.
     *
     * <p><b>userId 와 dialect 를 모두 명시 전달한다.</b> 채점은 {@code EvalExecutionService} 의 plain
     * {@code Executors.newFixedThreadPool} 에서 돌아 SecurityContext 가 전파되지 않는데, 컨텍스트
     * 유도에 맡기면 <b>둘 다 예외가 아니라 조용히 틀린 결과</b>로 끝난다 — userId 는 다른(또는 빈)
     * manifest 를, dialect 는 postgres 폴백을 낳는다({@code EvalCaseSqlAnalyzer} 클래스doc). 게다가
     * pred 경로는 config 에서 dialect 를 가져오므로, 여기서 컨텍스트 유도를 쓰면 <b>같은 채점 안에서
     * gold 와 pred 가 다른 파서를 타는</b> 비대칭이 된다.
     *
     * <p>{@code dbConnection} 은 출발점이다 — gold 가 짚은 semantic table 이 다른 소스에 있으면 pred 와 같이 그
     * 소스로 옮겨 실행한다. 어느 소스에서 도는가는 SL resolve 가 정하고, gold 만 다른 규칙을 타면 소스가
     * 여럿인 Universe 에서 같은 질문의 정답과 pred 가 다른 DB 에서 나온다.
     */
    private SemanticSqlRequest goldRequest(String goldSql, EvalComparisonOptions options,
            Long universeId, DbSource dbConnection, String userId, String workflowId) {
        Long versionId = resolveCodeMappingVersionId(options.getVersionId(), universeId);
        SqlAnalysisService analyzer = null;
        if (dbConnection != null) {
            try {
                analyzer = evalCaseSqlAnalyzer.createShared(
                        versionId, dbConnection.resolveDialect(), userId);
            } catch (Exception e) {
                // 분석기를 못 만들면 후처리가 no-op 으로 내려간다 — 결과(0행 등)로 드러나게 한다.
                log.warn("[gold] 분석기 생성 실패, 후처리 없이 진행: {}", e.toString());
            }
        }
        return SemanticSqlRequest.builder()
                .sql(goldSql)
                .userId(userId)
                // Eval Profile 이 없으면 채점을 돌린 사람의 속성(이 스레드로 옮겨 온 것)으로 — pred 도 그 속성으로 shaping 된다.
                // 비워 두면 placeholder 형 규칙은 gold 만 fail-closed 되고 deny 규칙은 gold 만 늘 거부돼 두 쪽이 다른 기준에 선다.
                .attributes(options.getRequestAttributes() != null
                        ? options.getRequestAttributes() : RequestAttributeContext.current())
                .connection(dbConnection)
                .versionId(versionId)
                .option(SqlExecutionOption.EXECUTE)
                .logCtx("gold:" + workflowId)
                .analysis(analyzer)
                .shapeTimeoutMs(accessShapeTimeoutMs())
                .followsSource(true)
                .build();
    }

    /**
     * 대체 gold 재시도 (multi-gold). 주 gold 로 Result 축이 실패했을 때만
     * 등록된 대체 gold 를 순서대로 실행·재평가해, pred 가 그 중 하나와 동치면 그 결과를 통과로 채택한다.
     *
     * <p>게이트: <b>실제 비교 실패만</b> 구제한다 — pred 가 유효한 SQL 결과(pending 아님 · {@code isSuccess} ·
     * SQL 존재)이고 Result 축이 false 일 때만 진입. 그 외(주 gold 통과·ReQuestion·SQL 미생성·에러)는 원 결과를
     * 그대로 반환하며 대체 gold 를 실행하지 않는다 → 통과 케이스의 비용 불변, 무의미한 재실행 없음.
     *
     * <p>각 대체 gold 는 주 gold 와 동일하게 template 치환 → {@link #executeGold}(셰이핑/역매핑)를 거치고,
     * 별개 throwaway workflowId 로 실행된다(독립 baseline). {@code evaluateAfterNl2sqlResponse} 는 동일 응답
     * 을 넘겨 순수 재평가하므로 Time·Trajectory 축은 그대로 유지된다. 통과 시 {@code goldSql}=매칭된 대체 gold,
     * {@code matchedGoldVariant}=1-based 인덱스로 표시한다. 개별 대체 gold 실행/평가 예외는 그 변형만 스킵하되,
     * 채점 임시 디스크 실패({@link SpillException})는 스킵하지 않고 던져 케이스를 오류로 끝낸다 — 주 gold 비교와 같다.
     */
    EvalComparisonResult applyAltGoldRetry(EvalComparisonResult primary, EvalCase test,
            EvalComparisonOptions options, String userId, GoldRun primaryGold, boolean storedCoordinate,
            PredResponse response, List<AltGoldSql> rawAltGoldSqls, String workflowId, LongSupplier elapsedMs,
            TrajectoryExpectation expectation) {
        if (rawAltGoldSqls == null || rawAltGoldSqls.isEmpty()) return primary;
        if (Boolean.TRUE.equals(primary.getResultPassed())) return primary;
        if (primary.isPending() || response == null || response.failed() || response.scored() == null) {
            return primary;
        }
        DbSource dbConnection = primaryGold.startConnection();

        int variant = 0;
        for (AltGoldSql alt : rawAltGoldSqls) {
            if (alt == null || alt.getSql() == null || alt.getSql().isBlank()) continue;
            variant++;
            try {
                GoldSqlTemplateResolver.Resolved altGold = GoldSqlTemplateResolver.resolveWithTrace(alt.getSql());
                String altWorkflowId = UUID.randomUUID().toString();
                EvalComparisonResult altResult;
                try (GoldRun altGoldRun = executeGold(altGold, dbConnection, storedCoordinate, test.getUniverseId(),
                        options, userId, altWorkflowId)) {
                    altResult = evaluateAfterNl2sqlResponse(
                            test, options, response, altGoldRun, altGold.sql(), workflowId, elapsedMs,
                            expectation, userId);
                }
                if (Boolean.TRUE.equals(altResult.getResultPassed())) {
                    altResult.setMatchedGoldVariant(variant);
                    altResult.setMatchedGoldReason(alt.getReason());
                    // 채택된 결과가 주 결과를 대신한다 — 주 gold 쪽이 닿았던 사실도 잃지 않게 합친다.
                    altResult.setSensitiveTouched(altResult.isSensitiveTouched() || primary.isSensitiveTouched());
                    return altResult;
                }
            } catch (SpillException e) {
                // 그 변형이 못 도는 게 아니라 비교를 끝까지 못 한 것이다 — 일부만 견준 판정(주 gold 의 Fail)으로 두지 않는다.
                throw e;
            } catch (Exception e) {
                log.warn("[alt gold] 변형 {} 실행/평가 실패 (스킵) - workflowId: {}, err: {}",
                        variant, workflowId, loggableReason(e));
            }
        }
        return primary;
    }

    /**
     * 응답을 받은 뒤의 판정 후처리.
     *
     * <p>Masking 재료는 전 행으로 만들고 결과에는 앞·뒤 행만 남긴다 — {@code goldRun} 의 범위가 닫히면 그 너머 행은
     * 없다.
     */
    EvalComparisonResult evaluateAfterNl2sqlResponse(EvalCase test, EvalComparisonOptions options,
            PredResponse response, GoldRun goldRun, String goldSql,
            String workflowId, LongSupplier elapsedMs, TrajectoryExpectation expectation, String userId) {
        EvalComparisonResult r = compareAfterNl2sqlResponse(test, options, response, goldRun, goldSql, workflowId,
                elapsedMs, expectation, userId);
        return retain(markSensitive(r, goldRun, response));
    }

    /** 결과표 저장·미리보기가 읽는 앞·뒤 행만 남긴다 — 채점 범위를 닫기 전에 부른다. */
    private EvalComparisonResult retain(EvalComparisonResult r) {
        if (r != null) {
            r.setGoldResult(RetainedRows.retain(r.getGoldResult(), retainedHeadRows(), ResultPreview.EDGE));
            r.setPredResult(RetainedRows.retain(r.getPredResult(), retainedHeadRows(), ResultPreview.EDGE));
        }
        return r;
    }

    private EvalComparisonResult compareAfterNl2sqlResponse(EvalCase test, EvalComparisonOptions options,
            PredResponse response, GoldRun goldRun, String goldSql,
            String workflowId, LongSupplier elapsedMs, TrajectoryExpectation expectation, String userId) {
        long nl2sqlTimeMs = response.nl2sqlTimeMs();
        List<ToolCallStepRecord> steps = response.toolCallSteps();
        SqlResult goldResult = goldRun.result();
        List<ExecutionRewrite> goldRewrites = goldRun.rewrites();
        boolean goldEmpty = goldResult == null || goldResult.isEmpty();
        String predSql = predSqlOf(response);
        List<ExecutionRewrite> predRewrites = predRewritesOf(response);
        String predUnshapedSql = predUnshapedSqlOf(response);
        String goldUnshapedSql = goldRun.unshapedSql();
        SqlResult predResult = predResultOf(response);
        String finalAnswer = response.text();
        Long sqlExecTimeMs = response.sqlExecTimeMs();
        Map<String, Integer> toolCallCounts = response.toolCallCounts();
        Integer totalToolCalls = response.totalToolCalls();

        // gold 가 못 돌았다 — 비교할 기준이 없으니 통과시키지 않는다. 되물음보다 먼저 본다(TI-I91 2행). pred 는 사람이 보라고 싣는다.
        if (goldRun.failure() != null) {
            String reason = GOLD_FAILED_PREFIX + goldRun.failure();
            if (response.waiting()) {
                // 되물음에 답해도 gold 는 여전히 돌지 않는다 — 판정 없는 대기로 남기지 않고 무엇을 되물었는지만 싣는다.
                reason += " / pred 가 되물었다: " + (finalAnswer != null ? finalAnswer : "");
            } else if (response.failed() || response.scored() == null) {
                reason += " / NL2SQL failed: " + (finalAnswer != null ? finalAnswer : "SQL 생성 실패");
            }
            return finalizeAxes(baseBuilder(workflowId, elapsedMs, nl2sqlTimeMs, sqlExecTimeMs, totalToolCalls, toolCallCounts,
                    steps)
                    .errorMessage(reason)
                    .finalAnswer(finalAnswer)
                    .predSql(predSql)
                    .predRewrites(predRewrites)
                    .predUnshapedSql(predUnshapedSql)
                    .goldSql(goldSql)
                    .goldRewrites(goldRewrites)
                    .goldUnshapedSql(goldUnshapedSql)
                    .predResult(predResult), test, options, /*resultPassed=*/false,
                    reason, Verdict.FAIL, null, toolCallCounts, totalToolCalls, steps, expectation,
                    nl2sqlTimeMs, sqlExecTimeMs);
        }

        // ReQuestion 대기 — 사용자 답변을 받아 그 workflowId 로 다시 불러야 한다.
        if (response.waiting()) {
            return baseBuilder(workflowId, elapsedMs, nl2sqlTimeMs, sqlExecTimeMs, totalToolCalls, toolCallCounts,
                    steps)
                    .pending(true)
                    .finalAnswer(response.text())
                    .questions(response.questions())
                    .predSql(predSql)
                    .predRewrites(predRewrites)
                    .predUnshapedSql(predUnshapedSql)
                    .goldSql(goldSql)
                    .goldRewrites(goldRewrites)
                    .goldUnshapedSql(goldUnshapedSql)
                    .goldResult(goldResult)
                    .predResult(predResult)
                    .build();
        }

        if (response.failed() || response.scored() == null) {
            String errMsg = finalAnswer != null ? finalAnswer : "SQL 생성 실패";
            String combined = goldEmpty
                    ? "Gold SQL 실행 결과가 비어있습니다 / NL2SQL failed: " + errMsg
                    : "NL2SQL failed: " + errMsg;
            return finalizeAxes(baseBuilder(workflowId, elapsedMs, nl2sqlTimeMs, sqlExecTimeMs, totalToolCalls, toolCallCounts,
                    steps)
                    .errorMessage(combined)
                    .finalAnswer(finalAnswer)
                    .predSql(predSql)
                    .predRewrites(predRewrites)
                    .predUnshapedSql(predUnshapedSql)
                    .goldSql(goldSql)
                    .goldRewrites(goldRewrites)
                    .goldUnshapedSql(goldUnshapedSql)
                    .goldResult(goldResult)
                    .predResult(predResult), test, options, /*resultPassed=*/false,
                    "NL2SQL failed", Verdict.FAIL, null, toolCallCounts, totalToolCalls, steps, expectation,
                    nl2sqlTimeMs, sqlExecTimeMs);
        }

        // gold 결과가 비어있으면 비교는 스킵하되, 생성된 SQL/결과는 반환
        if (goldEmpty) {
            return finalizeAxes(baseBuilder(workflowId, elapsedMs, nl2sqlTimeMs, sqlExecTimeMs, totalToolCalls, toolCallCounts,
                    steps)
                    .errorMessage("Gold SQL 실행 결과가 비어있습니다")
                    .finalAnswer(finalAnswer)
                    .predSql(predSql)
                    .predRewrites(predRewrites)
                    .predUnshapedSql(predUnshapedSql)
                    .goldSql(goldSql)
                    .goldRewrites(goldRewrites)
                    .goldUnshapedSql(goldUnshapedSql)
                    .goldResult(goldResult)
                    .predResult(predResult), test, options, /*resultPassed=*/false,
                    "Gold SQL 실행 결과가 비어있습니다", Verdict.FAIL, null, toolCallCounts, totalToolCalls, steps, expectation,
                    nl2sqlTimeMs, sqlExecTimeMs);
        }

        // 비교 (Result axis)
        EvalOptions evalOptions = withCodeDictionaries(buildEvalOptions(test.getConditionCols(),
                test.getIgnoreRowOrder(), test.getIgnoreColumnOrder(),
                test.getAllowExtraColumn(), test.getAllowWiderRange(), test.getCodeLabelEquivalent(),
                test.getTolerance(),
                options.getGlobalEvalSettings()), test, options, userId);
        // 모양은 양쪽 모두 해석을 마친 문장으로 읽는다 — 표시용 원문(goldSql·predSql)과 다른 문장이다.
        String goldShapeSql = goldRun.resolvedSql() != null && !goldRun.resolvedSql().isBlank()
                ? goldRun.resolvedSql() : goldSql;
        SqlEvalResult evalResult = ResultComparison.compare(goldShapeSql, predShapeSqlOf(response), goldRun.dialect(),
                goldResult, predResult, evalOptions, additivityLookupFor(test, options),
                notationLookupFor(test, options), !goldRun.assembled());

        return finalizeAxes(baseBuilder(workflowId, elapsedMs, nl2sqlTimeMs, sqlExecTimeMs, totalToolCalls, toolCallCounts,
                    steps)
                .finalAnswer(finalAnswer)
                .predSql(predSql)
                .predRewrites(predRewrites)
                .predUnshapedSql(predUnshapedSql)
                .goldSql(goldSql)
                .goldRewrites(goldRewrites)
                .goldUnshapedSql(goldUnshapedSql)
                .evalResult(evalResult)
                .goldResult(goldResult)
                .predResult(predResult), test, options, evalResult.isPass(),
                evalResult.getReason(), evalResult.getVerdict(), evalResult.getVerdictDetail(),
                toolCallCounts, totalToolCalls, steps, expectation,
                nl2sqlTimeMs, sqlExecTimeMs);
    }

    /**
     * gold 가 실행된 소스의 방언. <b>삼키지 않는다</b> — 여기 닿았다는 것은 gold 가 그 커넥션에서 이미
     * 실행됐다는 뜻이라 방언은 알려져 있어야 한다. 없으면 근사로 읽지 말고 그 자리에서 드러내야 한다.
     */
    private static String dialectOf(DbSource dbConnection) {
        return dbConnection.resolveDialect();
    }

    /** {@link #additivityLookupFor} 와 같은 version 해석 — 해석 실패는 미선언과 같다(표기를 바꾸지 않을 뿐). */
    private DeclaredNotation.Lookup notationLookupFor(EvalCase test, EvalComparisonOptions options) {
        // gold·pred 가 같은 열을 거듭 묻는다 — 한 케이스 안에서는 같은 (테이블, 컬럼) 을 한 번만 조회한다.
        Map<List<String>, Optional<String>> answers = new ConcurrentHashMap<>();
        AtomicBoolean warned = new AtomicBoolean();
        return (table, column) -> answers.computeIfAbsent(Arrays.asList(table, column), key -> {
            try {
                Long versionId = resolveCodeMappingVersionId(options.getVersionId(), test.getUniverseId());
                return columnNotationLookup.forVersion(versionId).lookup(table, column);
            } catch (RuntimeException e) {
                warnLookupFailureOnce(warned, "Notation", table, column, e);
                return Optional.empty();
            }
        });
    }

    /**
     * roll-up 검사가 쓸 가산성 조회 — version 해석은 조회가 실제로 일어날 때까지 미룬다(해석 실패는 미선언과
     * 같다: Undecidable로 떨어질 뿐 채점을 멈추지 않는다).
     */
    private ResultDerivability.AdditivityLookup additivityLookupFor(EvalCase test, EvalComparisonOptions options) {
        AtomicBoolean warned = new AtomicBoolean();
        return (table, column) -> {
            try {
                Long versionId = resolveCodeMappingVersionId(options.getVersionId(), test.getUniverseId());
                return columnAdditivityLookup.forVersion(versionId).lookup(table, column);
            } catch (RuntimeException e) {
                warnLookupFailureOnce(warned, "가산성", table, column, e);
                return Optional.empty();
            }
        };
    }

    // 실패는 미선언과 같은 값(empty)이 되어 판정만으로는 둘을 가를 수 없다 — 로그로 가른다. 조회는 열마다 거듭
    // 불리므로 한 케이스에서 첫 실패만 남긴다.
    private static void warnLookupFailureOnce(AtomicBoolean warned, String what, String table, String column,
            RuntimeException e) {
        if (warned.compareAndSet(false, true)) {
            log.warn("{} 조회 실패 — 미선언으로 보고 채점 (table={}, column={}): {}", what, table, column, e.toString());
        }
    }

    /**
     * PRODUCES_SQL 턴의 축 마무리 — Result 축은 <b>호출자가 이미 판정해서</b> 넘긴다(여기서 다시 보지 않는다).
     *
     * <p>Time 축은 이 경로에만 있다. Trajectory은 {@link #evaluateTrajectoryAxis} 가 소유하며 모든 기대
     * 종류의 턴이 그것을 부른다 — 두 축을 여기서 같이 세우면 Time 의 활성 조건(SQL 턴 전용)이 Trajectory에
     * 옮아붙는다.
     */
    private EvalComparisonResult finalizeAxes(EvalComparisonResult.EvalComparisonResultBuilder builder,
                                              EvalCase test, EvalComparisonOptions options,
                                              boolean resultPassed, String resultFailReason,
                                              Verdict resultVerdict, String verdictDetail,
                                              Map<String, Integer> toolCallCounts,
                                              Integer totalToolCalls,
                                              List<ToolCallStepRecord> steps,
                                              TrajectoryExpectation expectation,
                                              Long nl2sqlTimeMs, Long sqlExecTimeMs) {
        AxisEvaluator.TimeThresholds timeT = AxisEvaluator.buildTimeThresholds(
                test, options.getGlobalMaxNl2sqlTimeMs(), options.getGlobalMaxSqlExecTimeMs());
        AxisEvaluator.AxisResult timeAxis = AxisEvaluator.evaluateTime(nl2sqlTimeMs, sqlExecTimeMs, timeT);
        timeAxis = annotateParallelRun(timeAxis, options);

        AxisEvaluator.AxisResult trajectoryAxis =
                evaluateTrajectoryAxis(test, options, totalToolCalls, toolCallCounts, steps, expectation);

        boolean overall = resultPassed && timeAxis.isPassed() && trajectoryAxis.isPassed();

        return builder
                .resultPassed(resultPassed)
                .resultFailReason(resultPassed ? null : resultFailReason)
                .resultVerdict(resultVerdict)
                .verdictDetail(verdictDetail)
                .timePassed(timeAxis.isPassed())
                .timeFailReason(timeAxis.getFailReason())
                .trajectoryPassed(trajectoryAxis.isPassed())
                .trajectoryFailReason(trajectoryAxis.getFailReason())
                .overallPassed(overall)
                .build();
    }

    /**
     * Trajectory 축의 단일 소유자 — 기대 종류와 무관하게 모든 턴 경로가 여기를 지난다.
     *
     * <p>한도는 케이스 레벨(모든 턴 공통)이고 기대 Trajectory·금지는 <b>턴 레벨</b>이라 호출자가 그 턴의
     * 선언을 넘긴다. 넘기지 않으면(null) 한도만 걸린다.
     */
    private AxisEvaluator.AxisResult evaluateTrajectoryAxis(EvalCase test, EvalComparisonOptions options,
                                                            Integer totalToolCalls,
                                                            Map<String, Integer> toolCallCounts,
                                                            List<ToolCallStepRecord> steps,
                                                            TrajectoryExpectation expectation) {
        AxisEvaluator.TrajectoryThresholds thresholds = AxisEvaluator.buildTrajectoryThresholds(
                test, options.getGlobalMaxTotalToolCalls());
        return AxisEvaluator.evaluateTrajectory(totalToolCalls, toolCallCounts, steps,
                thresholds, expectation, argumentNames(test, options, expectation));
    }

    /** 인자 술어가 없으면 manifest 를 읽지 않는다. 읽지 못하면 쓴 그대로 비교한다 — 채점을 멈출 일이 아니다. */
    private SemanticNames.Readings argumentNames(EvalCase test, EvalComparisonOptions options,
                                                 TrajectoryExpectation expectation) {
        if (expectation == null || !hasArgumentPredicates(expectation)) {
            return SemanticNames.Readings.NONE;
        }
        try {
            Long versionId = resolveCodeMappingVersionId(options.getVersionId(), test.getUniverseId());
            if (versionId == null) {
                return SemanticNames.Readings.NONE;
            }
            SemanticLayerLoader loader = new SemanticLayerLoader(null, semanticService, versionId);
            return SemanticNames.of(loader.loadSemanticLayer()).readings();
        } catch (RuntimeException e) {
            log.warn("Trajectory 인자 이름 접기용 manifest 읽기 실패 (쓴 그대로 비교) - {}", e.toString());
            return SemanticNames.Readings.NONE;
        }
    }

    private static boolean hasArgumentPredicates(TrajectoryExpectation expectation) {
        List<ExpectedCall> calls = new ArrayList<>(expectation.expectedCallsOrEmpty());
        calls.addAll(expectation.prohibitedCallsOrEmpty());
        return calls.stream().anyMatch(c -> c != null && c.getArguments() != null && !c.getArguments().isEmpty());
    }

    private EvalComparisonResult.EvalComparisonResultBuilder baseBuilder(
            String workflowId, LongSupplier elapsedMs, long nl2sqlTimeMs, Long sqlExecTimeMs,
            Integer totalToolCalls, Map<String, Integer> toolCallCounts,
            List<ToolCallStepRecord> toolCallSteps) {
        return EvalComparisonResult.builder()
                .workflowId(workflowId)
                .executionTimeMs(elapsedMs.getAsLong())
                .nl2sqlTimeMs(nl2sqlTimeMs)
                .sqlExecTimeMs(sqlExecTimeMs)
                .totalToolCalls(totalToolCalls)
                .toolCallCounts(toolCallCounts)
                .toolCallSteps(toolCallSteps);
    }

    /**
     * 병렬 run 의 Time 축 실패에 그 사실을 덧붙인다 — 측정된 nl2sql 소요에 풀 슬롯 대기시간이
     * 섞여 있어서, 안 적으면 같은 케이스가 창구에 따라 다른 이유로 느려 보인다. 판정 자체는 건드리지
     * 않는다(임계는 운영자가 고른 값이고, 실행 방식이 그것을 완화하지 않는다).
     */
    private static AxisEvaluator.AxisResult annotateParallelRun(AxisEvaluator.AxisResult timeAxis,
                                                                EvalComparisonOptions options) {
        if (timeAxis.isPassed() || options == null || options.isSequential()) return timeAxis;
        return AxisEvaluator.AxisResult.fail(
                timeAxis.getFailReason() + " (병렬 실행 — 대기시간 포함)");
    }

    /**
     * EvalOptions 조립. 개별 테스트 설정이 우선이며, 값이 null인 항목만 global이 fallback으로 채운다.
     */
    static EvalOptions buildEvalOptions(String conditionCols,
                                        Boolean ignoreRowOrder, Boolean ignoreColumnOrder,
                                        Boolean allowExtraColumn, Boolean allowWiderRange,
                                        Boolean codeLabelEquivalent, Double tolerance,
                                        EvalOptions globalOverride) {
        EvalOptions g = globalOverride != null ? globalOverride : EvalOptions.DEFAULTS;
        return EvalOptions.builder()
                .conditionCols(ConditionColsConverter.parse(conditionCols))
                .ignoreRowOrder(ignoreRowOrder != null ? ignoreRowOrder : g.isIgnoreRowOrder())
                .ignoreColumnOrder(ignoreColumnOrder != null ? ignoreColumnOrder : g.isIgnoreColumnOrder())
                .allowExtraColumn(allowExtraColumn != null ? allowExtraColumn : g.isAllowExtraColumn())
                // 둘 다 비면 null — 제품 기본은 gold 의 열 종류가 정한다.
                .tolerance(tolerance != null ? tolerance : g.getTolerance())
                // 제품 기본값이 없다 — 둘 다 비면 null 이고, 판정은 Range 로 남는다.
                .allowWiderRange(allowWiderRange != null ? allowWiderRange : g.getAllowWiderRange())
                // 제품 기본값은 끔 — 둘 다 비면 null 이고 null 은 끔으로 읽힌다.
                .codeLabelEquivalent(codeLabelEquivalent != null ? codeLabelEquivalent : g.getCodeLabelEquivalent())
                .build();
    }

    // 옵션이 꺼졌으면 사전을 찾지 않는다 — 대부분의 채점은 이 비용을 내지 않는다.
    private EvalOptions withCodeDictionaries(EvalOptions evalOptions, EvalCase test, EvalComparisonOptions options,
                                             String userId) {
        if (!Boolean.TRUE.equals(evalOptions.getCodeLabelEquivalent()) || reverseCodeMappingApplier == null) {
            return evalOptions;
        }
        Long versionId = resolveCodeMappingVersionId(options.getVersionId(), test.getUniverseId());
        return evalOptions.toBuilder()
                .codeDictionaries(reverseCodeMappingApplier.dictionaries(userId, versionId))
                .build();
    }

    /**
     * gold 결과에 pred({@code ExecuteSqlHandler})와 동일한 code→label 역매핑을 적용해 비교 기반을 label
     * 공간으로 통일한다 — gold(raw code) vs pred(label) 값 불일치로 인한 false-fail 방지
     * gold 도 pred 도 조건의 값은 쓴 그대로 돌고 매칭 공간은
     * 양쪽 모두 등록 코드 컬럼 전체이며 판정은 결과 컬럼이 하므로 pred 와 대칭이다. 역매핑
     * 사전은 코드값에만 매칭되므로 gold 가 이미 라벨을 반환하면 no-op 으로 안전하다(idempotent-safe).
     *
     * <p>셀 값은 캐리어 rows 를 <b>in-place</b> 로 덮는다. 헤더까지 {@code VARCHAR} 로 re-type
     * 하는 이유는 헤더가 값에 대해 거짓말하지 않게 하기 위해서다 — eval 은 값 기반이라 판정은
     * 안 바뀌지만, 캐리어를 소비하는 preview/persist 가 정직한 헤더를 갖는다.
     */
    private SqlResult applyGoldReverseCodeMapping(SqlResult goldResult,
            Map<String, String> selectAliasTrace, SelectAliasTrace.Concatenations concatenations,
            EvalComparisonOptions options, Long universeId, String userId) {
        if (reverseCodeMappingApplier == null || goldResult == null || goldResult.isEmpty()) {
            return goldResult;
        }
        Long codeMapVersionId = resolveCodeMappingVersionId(options.getVersionId(), universeId);
        Set<Integer> mappedCols = reverseCodeMappingApplier.apply(userId, codeMapVersionId,
                new ReverseCodeMappingApplier.Evidence(selectAliasTrace, concatenations, null), goldResult);
        return retypeCodeMappedColumnsToVarchar(goldResult, mappedCols);
    }

    /**
     * {@code mappedCols} 인덱스의 헤더 타입을 {@link ColumnType#VARCHAR} 로 바꾼 캐리어 사본.
     * pred 경로({@code ExecuteSqlHandler.retypeCodeMappedColumnsToVarchar})와 대칭. 바꿀 게 없으면
     * (매핑 없음/이미 VARCHAR) 원본을 그대로 반환한다. 행 배열은 공유한다({@code withColumns}).
     */
    private static SqlResult retypeCodeMappedColumnsToVarchar(SqlResult result, Set<Integer> mappedCols) {
        if (result == null || mappedCols == null || mappedCols.isEmpty()) {
            return result;
        }
        List<ColumnHeader> columns = result.columns();
        List<ColumnHeader> out = null;
        for (int idx : mappedCols) {
            if (idx >= 0 && idx < columns.size() && columns.get(idx).type() != ColumnType.VARCHAR) {
                if (out == null) {
                    out = new ArrayList<>(columns);
                }
                out.set(idx, out.get(idx).withType(ColumnType.VARCHAR));
            }
        }
        return out != null ? result.withColumns(out) : result;
    }

    /**
     * gold 역매핑에 쓸 code mapping versionId 해석. pred 경로(customer flow 의 main version resolve)와
     * 동일 규약 — 명시된 versionId 우선, null 이면 dbConnection 의 active main 으로 resolve
     * (silent fallback 금지). main version 미초기화면 명시 에러.
     */
    private Long resolveCodeMappingVersionId(Long versionId, Long universeId) {
        if (versionId != null) {
            return versionId;
        }
        return slVersionService.findMainVersionForUniverse(universeId)
                .map(LayerVersion::getVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Main version이 초기화되지 않았습니다 (universeId=" + universeId + ")"));
    }

    /**
     * gold 의 출발 DbSource — 좌표가 있으면 그것, 없으면 케이스 Universe 의 기본 좌표. 실제로 도는
     * 소스는 {@link #executeGold} 에서 SL resolve 가 정한다. 소스가 여럿인 것은 결핍이 아니라 정상 구성이라
     * 여기서 던지지 않는다 — 좌표 없이 semantic table 을 하나도 안 짚은 gold 를 거절하는 것은 {@link #executeGold} 다.
     *
     * <p>좌표가 케이스의 Universe 소스가 아니면 기본 좌표로 내려가지 않고 던진다 — 조용히 내려가면 그
     * 순간부터 정답이 다른 DB 에서 나온다.
     */
    private DbSource resolveDbConnection(EvalCase test, Long goldSourceId) {
        if (goldSourceId != null) {
            Long owner = universeService.universeIdOfBinding(goldSourceId);
            if (test.getUniverseId() != null && !Objects.equals(owner, test.getUniverseId())) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "Gold 의 실행 좌표가 이 Eval Case 의 Universe 의 DB Source 가 아닙니다 (evalCaseId=" + test.getId() + ")");
            }
            return universeService.dbConnectionForBinding(goldSourceId)
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                            "Gold 가 가리키는 DB Source 를 찾을 수 없습니다: " + goldSourceId));
        }
        return universeService.defaultDbConnectionForUniverse(test.getUniverseId())
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "이 Gold 를 돌릴 DB Source 가 없습니다 — Eval Case 의 Universe 가 DB Source 를 하나도 안 들었습니다."));
    }
}

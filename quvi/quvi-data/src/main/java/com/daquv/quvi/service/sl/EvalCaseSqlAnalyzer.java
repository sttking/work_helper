package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.ExpressionMatcher;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.ExpressionCandidate;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchItem;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsBatchOutcome;
import com.daquv.quvi.service.sl.expr.ExpressionMatcher.MatchExpressionsResult;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.util.Async;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * EvalCase goldSql 을 분석·매칭하는 진입점.
 *
 * <p>⚠️ <b>SecurityContext 가 없는 스레드(배치·executor·백그라운드)는 userId 와 dialect 를 명시하는
 * 오버로드를 써야 한다.</b> 둘 다 <b>조용히</b> 틀린 결과가 되지 실패하지 않는다:
 * <ul>
 *   <li><b>userId</b> — manifest loader 가 그 사용자의 SL 을 싣는다. null 이면 예외가 아니라 다른
 *       (또는 빈) manifest 로 분석해, 치환·참조 추출이 조용히 어긋난다.</li>
 *   <li><b>dialect</b> — 유도에 실패하면 postgres 로 떨어진다. Oracle 등 비-postgres SQL 이
 *       파싱에 실패하거나 다른 문법으로 re-emit 되는데, 에러가 아니라 잘못된 결과로 나타난다.
 *       (명시하지 않으면 versionId 의 universe 기본 소스에서 푼다 —
 *       {@link SlAnalyzerContext#resolveDialectForVersion}. 다른 소스를 겨냥할 때만 명시한다.)</li>
 * </ul>
 * 둘 중 어느 쪽도 스택트레이스를 남기지 않으므로, 배치 경로에서는 둘 다 명시한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalCaseSqlAnalyzer {

    private final SemanticService semanticService;
    private final SqlServiceFactory sqlServiceFactory;
    private final SlAnalyzerContext slAnalyzerContext;

    // 백그라운드는 dialect 를 넘기는 아래 오버로드를 쓸 것 (클래스doc).
    public AnalyzeSqlResult analyze(Long versionId, String sql) {
        return analyze(versionId, sql, null);
    }

    public AnalyzeSqlResult analyze(Long versionId, String sql, String dialectOverride) {
        return analyzeChecked(sql, () -> buildClient(versionId, dialectOverride));
    }

    /**
     * 이미 만들어 둔 client 로 분석. {@link #createShared(Long)} 로 만든 client 를 N 건에 재사용하면
     * manifest DB 로드가 1 회로 접힌다. {@code client} 가 null 이면 {@link #analyze(Long, String)} 과 동일.
     *
     * <p>{@code analyze} 오버로드로 두지 않은 이유: {@code analyze(Long, String, String)} 와
     * null 인자에서 모호해진다.
     */
    public AnalyzeSqlResult analyzeWith(Long versionId, String sql, SqlAnalysisService client) {
        if (client == null) {
            return analyze(versionId, sql);
        }
        return analyzeChecked(sql, () -> client);
    }

    // client 를 supplier 로 받는 이유: client 생성에서 나는 예외도 같은 분석 실패로 감싼다.
    private AnalyzeSqlResult analyzeChecked(String sql, Supplier<SqlAnalysisService> client) {
        requireSql(sql);
        try {
            return client.get().analyze(sql, false);
        } catch (BusinessException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("[EvalCaseSqlAnalyzer] analyze failed — sqlLength={}, msg={}", sql.length(), e.getClass().getSimpleName());
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Eval Case goldSql 분석 실패: " + e.getMessage());
        }
    }

    private static void requireSql(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Eval Case goldSql 이 비어 있습니다.");
        }
    }

    /**
     * Batch 분석용 공유 인스턴스 생성. SemanticLayerLoader 가 인스턴스 캐시를 가지므로,
     * 같은 client 로 N회 analyze 를 호출하면 manifest DB 로드가 1회로 줄어든다.
     *
     * <p><b>요청 스레드 전용</b> — userId·dialect 를 모두 SecurityContext 에서 유도한다.
     * 배치 경로는 {@link #createShared(Long, String, String)} 을 쓸 것 (클래스doc).
     */
    public SqlAnalysisService createShared(Long versionId) {
        return buildClient(versionId, null);
    }

    /**
     * userId 와 dialect 를 모두 명시하는 변형 — 배치/백그라운드는 이쪽이다 (클래스doc).
     *
     * <p>dialect 가 틀렸을 때의 두 갈래: ① parse 실패로 Code Mapping 치환이 조용히 누락되거나
     * ② 다른 dialect 문법으로 re-emit 되어({@code SUBSTR} → {@code SUBSTRING(x FROM 1 FOR 2)},
     * Oracle {@code (+)} → {@code col()}) 실행 시 DB 에러가 난다.
     *
     * <p>구체 사례: eval 채점은 {@code EvalExecutionService} 의 plain
     * {@code Executors.newFixedThreadPool} 에서 돌아 SecurityContext 가 전파되지 않는다. gold forward
     * Code Mapping 이 이 오버로드를 쓰지 않으면 gold 가 postgres 로 파싱돼 치환이 빠지고, gold SQL 이
     * 등록 명칭(예: {@code '지출'}) 그대로 실행된다 — 코드 컬럼에는 코드값만 있으므로 0행 → 영구 FAIL
     *
     * @param dialect null/blank 면 userId 기준으로 컨텍스트 유도.
     * @param userId  null/blank 면 SecurityContext 유도 — 배치 스레드에서는 반드시 넘길 것.
     */
    public SqlAnalysisService createShared(Long versionId, String dialect, String userId) {
        return buildClient(versionId, dialect, userId);
    }

    public MatchExpressionsResult matchExpressions(Long versionId, String sql,
                                                   List<ExpressionCandidate> candidates) {
        return matchExpressions(versionId, sql, candidates, null);
    }

    public MatchExpressionsResult matchExpressions(Long versionId, String sql,
                                                   List<ExpressionCandidate> candidates,
                                                   String dialectOverride) {
        requireSql(sql);
        // expression 매칭은 manifest 비의존이라 client 없이 방언만 푼다.
        return ExpressionMatcher.match(
                sql, resolveDialect(versionId, dialectOverride), candidates);
    }

    /**
     * Batch 변형 — items 의 (evalCaseId, goldSql) 묶음을 한 번에 처리한다. expression body 파싱이
     * batch 당 1 회로 줄어 N tests × M expressions 의 비용이 N + M 으로 떨어진다.
     * blank sql 인 item 은 호출자가 미리 걸러 보내야 한다.
     *
     * <p>⚠️ 여기서 나는 예외를 호출자가 chunk 단위로 삼키면, 라벨이 빈 채 캐시되어
     * <b>retrieval 품질만 조용히</b> 떨어진다.
     */
    public CompletableFuture<MatchExpressionsBatchOutcome> matchExpressionsBatchAsync(
            Long versionId, List<MatchExpressionsBatchItem> items,
            List<ExpressionCandidate> candidates, String dialectOverride) {
        if (items == null || items.isEmpty()) {
            return CompletableFuture.completedFuture(
                    new MatchExpressionsBatchOutcome(List.of(), List.of()));
        }
        String dialect = resolveDialect(versionId, dialectOverride);
        // 호출자가 async 계약에 얹혀 있어 그대로 둔다 — 이제 원격 호출이 아니라 CPU 작업이고,
        // 배치가 커질 수 있어 요청 스레드에서 통째로 돌리지 않는다.
        return Async.supplyAsync(() -> ExpressionMatcher.matchBatch(items, dialect, candidates));
    }

    private SqlAnalysisService buildClient(Long versionId, String dialectOverride) {
        return buildClient(versionId, dialectOverride, null);
    }

    // userIdOverride 가 있으면 SecurityContext 를 타지 않는다 — 배치 스레드 전용 경로.
    private SqlAnalysisService buildClient(Long versionId, String dialectOverride,
                                               String userIdOverride) {
        String userId = userIdOverride != null && !userIdOverride.isBlank()
                ? userIdOverride
                : slAnalyzerContext.currentUserIdOrNull();
        return sqlServiceFactory.createSqlAnalysis(versionId, userId,
                resolveDialect(versionId, dialectOverride), semanticService);
    }

    private String resolveDialect(Long versionId, String dialectOverride) {
        if (dialectOverride != null && !dialectOverride.isBlank()) {
            return dialectOverride;
        }
        return slAnalyzerContext.resolveDialectForVersion(versionId);
    }
}

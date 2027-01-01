package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.util.Async;
import java.util.ArrayList;
import com.daquv.quvi.service.sl.ExprDialect;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ExpressionExprAnalyzer {

    private final SemanticService semanticService;
    private final SqlServiceFactory sqlServiceFactory;
    private final SlAnalyzerContext slAnalyzerContext;

    public AnalyzeSqlResult analyze(Long versionId, String expr) {
        return analyze(versionId, expr, null);
    }

    /**
     * 그 방언으로 읽는다 — 소스가 여럿인 Universe 에서 조각이 속한 소스의 방언이 기본 소스의 것과 다를 때.
     * {@code client} 가 있으면 그 manifest 를 함께 쓰고, null 이면 그 방언의 client 를 새로 만든다.
     */
    public AnalyzeSqlResult analyzeIn(Long versionId, String expr, String dialect, SqlAnalysisService client) {
        return analyze(versionId, expr, client == null ? buildClient(versionId, dialect) : client.inDialect(dialect));
    }

    public AnalyzeSqlResult analyze(Long versionId, String expr, SqlAnalysisService analysisOverride) {
        if (expr == null || expr.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Expression expr 가 비어 있습니다.");
        }

        SqlAnalysisService client = analysisOverride != null
                ? analysisOverride
                : buildClient(versionId, null);

        // 콤마로 묶인 multi-projection set(여러 지표)도 그대로 파싱되고 reference 는 모든
        // projection 의 union 으로 잡힌다. 과거 `(expr) AS x` 래핑은 single-scalar 만 허용해
        // set 정의를 막던 SMQ 잔재였다.
        String wrapped = SlExprWrapper.wrapExpression(expr);
        try {
            return client.analyze(wrapped, false);
        } catch (Exception e) {
            // 여기서 로그하지 않는다 — 받는 쪽(GlobalExceptionHandler·호출부)이 cause 의 stack trace 와 함께 한 번 남긴다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Expression expr 분석 실패: " + e.getMessage(), e);
        }
    }

    /**
     * 여러 expression 본문의 references (tables + columns) 를 한 번에 추출. NL2SQL 프롬프트
     * expression scope 인덱스 cold-build 용 — 한 versionId 의 모든 expr 를 1회씩 analyze 한다.
     *
     * <p>비용 억제: (1) 단일 shared client 로 호출해 manifest DB 로드를 1회로 줄이고
     * ({@link com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer#createShared} 와 같은 정신),
     * (2) {@code SlExprReferenceBatch.ANALYZE_CHUNK_SIZE} 단위 bounded 병렬로 wall-clock 을 줄인다. per-expr 실패는
     * 해당 body 를 {@link ExprReferences#empty()} 로 채워 caller 가 graceful degradation 하도록 한다
     * (scope 판정에서 "근거 없음 → keep").
     *
     * <p><b>dialect</b>: 본문마다 그것이 읽는 소스의 방언이다({@link ExprDialect}). {@code analysisOverride} 는 그
     * manifest 만 쓰인다 — 방언은 본문이 정한다.
     *
     * <p>{@code analysisOverride} 는 NL2SQL 프롬프트 경로처럼 SecurityContext 가 없는 async worker thread 에서
     * ThreadLocal(userId) 해석이 실패해 cold-build 가 통째로 throw 되는 것을 막는다. null 이면 인증
     * 컨텍스트(SecurityContext)에서 client 를 빌드 (admin CRUD 경로).
     *
     * @return body → ExprReferences (입력 순서 보존, blank/중복 body 는 제거됨)
     */
    public Map<String, ExprReferences> analyzeReferences(Long versionId,
                                                         Collection<String> exprBodies,
                                                         SqlAnalysisService analysisOverride) {
        if (exprBodies == null || exprBodies.isEmpty()) {
            return new LinkedHashMap<>();
        }
        SqlAnalysisService client = analysisOverride != null
                ? analysisOverride
                : buildClient(versionId, null);
        return SlExprReferenceBatch.analyze(client, exprBodies, SlExprWrapper::wrapExpression,
                ExprDialect.of(slAnalyzerContext, versionId), "ExpressionExprAnalyzer");
    }

    private SqlAnalysisService buildClient(Long versionId, String dialectOverride) {
        return sqlServiceFactory.createSqlAnalysis(versionId, slAnalyzerContext.currentUserIdOrNull(),
                resolveDialect(versionId, dialectOverride), semanticService);
    }

    private String resolveDialect(Long versionId, String dialectOverride) {
        if (dialectOverride != null && !dialectOverride.isBlank()) {
            return dialectOverride;
        }
        return slAnalyzerContext.resolveDialectForVersion(versionId);
    }
}

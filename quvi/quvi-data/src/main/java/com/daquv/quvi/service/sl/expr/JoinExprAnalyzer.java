package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.service.sl.ExprDialect;
import com.daquv.quvi.service.sl.SlAnalyzerContext;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.SqlServiceFactory;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class JoinExprAnalyzer {

    public static final String WRAPPER_DUMMY_TABLE = "x_dummy_t";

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
                    "Join expr가 비어 있습니다.");
        }

        SqlAnalysisService client = analysisOverride != null
                ? analysisOverride
                : buildClient(versionId, null);

        // 저장된 join 조각은 JOIN 절 · FROM 절 · 술어만 세 관형이 섞여 있다 — 관형별 래핑은
        // SlExprWrapper 가 expression 과 공유한다.
        String wrapped = SlExprWrapper.wrapJoin(expr);
        try {
            return client.analyze(wrapped, false);
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "Join expr 분석 실패: " + e.getMessage(), e);
        }
    }

    /**
     * 여러 join 조각의 references 를 한 번에 추출 — join 인접 인덱스 cold-build 용.
     * {@link ExpressionExprAnalyzer#analyzeReferences} 의 join 관형 쌍둥이다.
     *
     * <p>계약: {@link #analyze} 와 달리 <b>던지지 않는다</b>. per-expr 실패는 빈 refs 가 되고,
     * 인접 인덱스는 그 엣지가 없는 것으로 본다 — 좁힘이 덜 되는 쪽으로 기운다.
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
        return SlExprReferenceBatch.analyze(client, exprBodies, SlExprWrapper::wrapJoin,
                ExprDialect.of(slAnalyzerContext, versionId), "JoinExprAnalyzer");
    }

    /**
     * join 조각들이 같다고 건 물리 컬럼 쌍 — SL 이름을 물리 이름으로 바꾼 뒤 ON 의 {@code 컬럼 = 컬럼} 을 모은다.
     *
     * <p>계약: 분석기가 읽지 못한 조각({@code !isValid()})만 쌍이 없는 것으로 본다. 분석 자체가 실패하면(manifest
     * 로드 등) 던진다 — 쓰는 쪽(역매핑)에서 빈 쌍은 "근거 없음"이라, 삼키면 실패가 조용히 코드를 남긴다.
     * 조각마다 그것이 읽는 소스의 방언으로 읽는다({@link ExprDialect}).
     */
    public List<SelectAliasTrace.ColumnEquality> columnEqualities(Long versionId, Collection<String> exprBodies) {
        List<SelectAliasTrace.ColumnEquality> out = new ArrayList<>();
        if (exprBodies == null || exprBodies.isEmpty()) {
            return out;
        }
        ExprDialect dialects = ExprDialect.of(slAnalyzerContext, versionId);
        SqlAnalysisService client = buildClient(versionId, dialects.defaultDialect());
        for (String body : exprBodies) {
            if (body == null || body.isBlank()) {
                continue;
            }
            String wrapped = SlExprWrapper.wrapJoin(body);
            ExprDialect.Read read =
                    dialects.read(d -> (d == null ? client : client.inDialect(d)).analyze(wrapped, true));
            AnalyzeSqlResult result = read.result();
            if (!result.isValid()) {
                continue;
            }
            String physical = result.getRewrittenSql() != null ? result.getRewrittenSql() : wrapped;
            out.addAll(SelectAliasTrace.extractFragmentEqualities(
                    SqlAst.parseOne(physical, Dialect.of(read.dialect())), WRAPPER_DUMMY_TABLE));
        }
        return out;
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

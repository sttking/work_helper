package com.daquv.quvi.service.eval;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.service.sql.analyze.SemanticRewrite;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Gold SQL 의 {@code EXPRESSION('name')} 을 지금 정의로 편다 — gold 는 정답을 박아 두는 자리라, 나중에 expression 을
 * 고쳐도 잣대가 조용히 따라 움직이면 안 된다(그 고침이 맞았는지를 재는 것이 gold 다). 펴지 못하면 저장을 막는다.
 * 호출이 없으면 원문 그대로다.
 *
 * <p>저장 한 번(편집 한 건, 등록 한 batch, 가져오기 한 번)에 하나를 만들어 그 저장의 Gold SQL 모두에 쓴다 — client 를 만들 때마다
 * manifest 를 다시 싣는다. client 는 호출이 있는 Gold SQL 을 처음 만날 때 만든다.
 */
final class GoldCallExpander {
    private final Long versionId;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final ObjectProvider<FederationSqlRunner> federationSqlRunner;
    private SqlAnalysisService client;

    GoldCallExpander(Long versionId, EvalCaseSqlAnalyzer evalCaseSqlAnalyzer,
                     ObjectProvider<FederationSqlRunner> federationSqlRunner) {
        this.versionId = versionId;
        this.evalCaseSqlAnalyzer = evalCaseSqlAnalyzer;
        this.federationSqlRunner = federationSqlRunner;
    }

    /** @throws BusinessException 호출을 펴지 못했을 때 — 메시지가 그 까닭이다 */
    String expand(String goldSql) {
        if (!ExpressionCallGraph.mayCall(goldSql)) return goldSql;
        String perSource = expandPerSource(goldSql);
        if (perSource != null) return perSource;
        SemanticRewrite.Result expanded;
        try {
            if (client == null) client = evalCaseSqlAnalyzer.createShared(versionId);
            expanded = client.expandExpressionCalls(goldSql);
        } catch (RuntimeException e) {
            // 읽지 못하는 문장은 지금처럼 그대로 둔다 — 채점이 실행 에러로 드러낸다.
            return goldSql;
        }
        if (expanded.rejection() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Gold SQL 의 " + expanded.rejection().message());
        }
        return expanded.sql();
    }

    // source 를 걸치는 Gold 는 조각마다 제 source 의 방언으로 읽는다 — 문장 전체를 한 방언으로 읽으면 다른 source 의 조각에 쓴
    // EXPRESSION 본문이 그 방언의 문법에 맞지 않아 부를 수 없는 모양으로 거절된다. 나눠 돌 문장이 아니면 null.
    private String expandPerSource(String goldSql) {
        FederationSqlRunner runner = federationSqlRunner == null ? null : federationSqlRunner.getIfAvailable();
        if (runner == null) return null;
        try {
            return runner.rewriteFragments(goldSql, versionId, (fragment, dialect) -> expandFragment(fragment, dialect))
                    .orElse(null);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String expandFragment(String fragment, String dialect) {
        if (dialect == null || !ExpressionCallGraph.mayCall(fragment)) return fragment;
        SemanticRewrite.Result expanded;
        try {
            if (client == null) client = evalCaseSqlAnalyzer.createShared(versionId);
            expanded = client.inDialect(dialect).expandExpressionCalls(fragment);
        } catch (RuntimeException e) {
            return fragment;
        }
        if (expanded.rejection() != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Gold SQL 의 " + expanded.rejection().message());
        }
        return expanded.sql();
    }
}

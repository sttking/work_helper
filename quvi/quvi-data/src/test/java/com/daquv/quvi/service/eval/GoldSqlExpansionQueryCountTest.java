package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — Eval Case 를 한 번 저장할 때의 DB 쿼리 수는 그 저장에서 EXPRESSION 을 부르는 Gold SQL(turn 0·후속
 * 턴·대체 Gold) 수와 무관하다. Gold SQL 하나마다 분석 client 를 새로 만들면 그때마다 manifest 를 다시 실어, 일괄 등록이
 * 케이스 × Gold SQL 수만큼 manifest 를 읽는다.
 */
class GoldSqlExpansionQueryCountTest extends BaseUniverseIntegrationTest {

    private static final String CALL = "SELECT id FROM t_orders WHERE EXPRESSION('paid')";

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void registeringMoreCallingGoldSqlsDoesNotAddQueries() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");

        long few = countStatements(universeId, "few", 1);
        long many = countStatements(universeId, "many", 6);

        assertThat(many).isEqualTo(few);
    }

    private long countStatements(Long universeId, String branchName, int calls) {
        Long versionId = versionService.createBranchForUniverse(universeId, branchName, "b", "tester").getVersionId();
        expressionRepository.save(SemanticExpression.builder().name("paid")
                .versionId(versionId).expr("t_orders.amount > 0").referenceable(true).build());
        List<FollowUpTurn> turns = new ArrayList<>();
        List<AltGoldSql> alternatives = new ArrayList<>();
        for (int i = 0; i < calls; i++) {
            turns.add(new FollowUpTurn("그중 " + i + "번째", CALL));
            alternatives.add(new AltGoldSql(CALL + " AND id > " + i, "결제 기준을 금액으로 본다"));
        }
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion("결제된 주문");
        c.setGoldSql(CALL);
        c.setFollowUpTurns(turns);
        c.setAltGoldSqls(alternatives);
        entityManager.flush();
        entityManager.clear();

        Statistics stats = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, versionId, List.of(c)));
        entityManager.flush();
        long count = stats.getPrepareStatementCount();
        stats.setStatisticsEnabled(false);
        return count;
    }
}

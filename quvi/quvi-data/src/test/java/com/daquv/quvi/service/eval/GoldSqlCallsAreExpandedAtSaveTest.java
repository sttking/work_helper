package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.ExportScope;
import com.daquv.quvi.service.sl.io.SlExportImportService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 사람이 쓴 Gold SQL 은 turn 0 만이 아니라 후속 턴과 대체 gold 까지 저장할 때 그때의 정의로 호출을 펼쳐
 * 둔다. 펼치지 않으면 채점 때마다 그때의 정의로 펼쳐져 같은 케이스의 정답이 정의를 따라 움직인다. Semantic Layer 가져오기의
 * Eval Case 도 같고, 펼치지 못한 항목은 들이지 않고 경고로 남긴다 — 짝이 있던 Eval Case 는 지금 값 그대로다.
 *
 * Rule: SL-I28
 */
class GoldSqlCallsAreExpandedAtSaveTest extends BaseUniverseIntegrationTest {

    private static final String CALL = "SELECT id FROM t_orders WHERE EXPRESSION('paid')";

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private SlVersionService versionService;
    @Autowired private SemanticExpressionRepository expressionRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private SlExportImportService exportImportService;

    @Test
    void followUpAndAlternativeGoldAreStoredWithTheirCallsExpanded() {
        Long universeId = universeIdFor(1);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "gold", "b", "tester");
        expressionRepository.save(SemanticExpression.builder().name("paid")
                .versionId(branch.getVersionId()).expr("t_orders.amount > 0").referenceable(true).build());

        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion("결제된 주문");
        c.setGoldSql(CALL);
        c.setFollowUpTurns(List.of(new FollowUpTurn("그중 첫 건", CALL)));
        c.setAltGoldSqls(List.of(new AltGoldSql(CALL, "결제 기준을 금액으로 본다")));
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch.getVersionId(), List.of(c)));

        Integer id = evalCrudService.getEvalCases(universeId, branch.getVersionId()).get(0).getTests().get(0).getId();
        String key = String.valueOf(id);
        for (String field : List.of("goldSql", EvalCrudService.FIELD_FOLLOW_UP_TURNS, EvalCrudService.FIELD_ALT_GOLD_SQLS)) {
            assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, key, field)).as(field)
                    .doesNotContain("EXPRESSION(").contains("amount > 0");
        }
    }

    @Test
    void importedGoldIsStoredWithItsCallsExpanded() {
        Long versionId = branchWithPaid();
        Map<String, Object> item = entry("결제된 주문", CALL);
        item.put(EvalCrudService.FIELD_FOLLOW_UP_TURNS, List.of(Map.of("question", "그중 첫 건", "goldSql", CALL)));
        item.put(EvalCrudService.FIELD_ALT_GOLD_SQLS, List.of(Map.of("sql", CALL, "reason", "결제 기준을 금액으로 본다")));

        importCases(versionId, item);

        String key = String.valueOf(evalCaseIdOf(versionId, "결제된 주문"));
        for (String field : List.of("goldSql", EvalCrudService.FIELD_FOLLOW_UP_TURNS, EvalCrudService.FIELD_ALT_GOLD_SQLS)) {
            assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, key, field)).as(field)
                    .doesNotContain("EXPRESSION(").contains("amount > 0");
        }
    }

    @Test
    void importedGoldWhoseCallsCannotBeExpandedIsNotStored() {
        Long universeId = universeIdFor(1);
        Long versionId = branchWithPaid();
        EvalCaseRequest existing = new EvalCaseRequest();
        existing.setInputQuestion("기존 질문");
        existing.setGoldSql("SELECT 2");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, versionId, List.of(existing)));
        String unknown = "SELECT id FROM t_orders WHERE EXPRESSION('nope')";
        Map<String, Object> followUp = entry("새 질문", "SELECT 3");
        followUp.put(EvalCrudService.FIELD_FOLLOW_UP_TURNS, List.of(Map.of("question", "그중 첫 건", "goldSql", unknown)));

        Map<String, Object> summary = importCases(versionId, entry("기존 질문", unknown), followUp);

        var tests = evalCrudService.getEvalCases(universeId, versionId).get(0).getTests();
        assertThat(tests).hasSize(1);
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(tests.get(0).getId()), "goldSql"))
                .isEqualTo("SELECT 2");
        @SuppressWarnings("unchecked")
        List<String> warnings = (List<String>) summary.get("warnings");
        assertThat(warnings).anySatisfy(w -> assertThat(w).contains("1번째 항목").contains("Gold SQL"));
        assertThat(warnings).anySatisfy(w -> assertThat(w).contains("2번째 항목").contains("Gold SQL"));
    }

    private Long branchWithPaid() {
        Long universeId = universeIdFor(1);
        if (versionService.findMainVersionForUniverse(universeId).isEmpty()) {
            versionService.createVersionForUniverse(universeId, "init");
        }
        LayerVersion branch = versionService.createBranchForUniverse(universeId, "gold-import", "b", "tester");
        expressionRepository.save(SemanticExpression.builder().name("paid")
                .versionId(branch.getVersionId()).expr("t_orders.amount > 0").referenceable(true).build());
        return branch.getVersionId();
    }

    @SafeVarargs
    private Map<String, Object> importCases(Long versionId, Map<String, Object>... items) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("evalCases", List.of(items));
        return exportImportService.mergeImport(versionId, payload, ExportScope.SL);
    }

    private static Map<String, Object> entry(String question, String goldSql) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inputQuestion", question);
        m.put("goldSql", goldSql);
        return m;
    }

    private Integer evalCaseIdOf(Long versionId, String question) {
        return evalCrudService.getEvalCases(universeIdFor(1), versionId).get(0).getTests().stream()
                .filter(t -> question.equals(t.getInputQuestion())).findFirst().orElseThrow().getId();
    }
}

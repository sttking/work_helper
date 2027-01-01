package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Semantic Layer 변경 때문에 merge 가 Eval Case 를 지우거나 고치지 않는다. merge 가 지우는 Model 을
 * Gold SQL 이 참조해도 새 main 에 그 Eval Case 가 같은 gold 로 남는다 — 그 Eval Case 가 실패하는 것이 측정값이다.
 *
 * Rule: SL-I45
 */
class MergeLeavesEvalCasesTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SemanticLayerService semanticLayerService;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;

    @Test
    void aMergeThatDeletesATableLeavesTheEvalCasesThatReferenceIt() {
        String table = "mlt_" + UUID.randomUUID().toString().substring(0, 6);
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion main = versionService.createVersionForUniverse(universeId, "init");
        tableRepository.saveAndFlush(SemanticTable.builder()
                .versionId(main.getVersionId())
                .universeSourceId(universeSourceIdFor(DB_CONN_ID))
                .name(table)
                .tableName(table)
                .build());
        EvalCase test = evalCaseRepository.saveAndFlush(EvalCase.builder().universeId(universeId)
                .versionId(main.getVersionId()).caseKey(EvalCaseVersionService.newCaseKey()).displayNo(1).build());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(test.getId()), "goldSql",
                "SELECT COUNT(*) FROM " + table);

        LayerVersion branch = versionService.createBranchForUniverse(universeId, "del-" + table, "b", "tester");
        SemanticTable inBranch = tableRepository.findByVersionIdOrderByNameAsc(branch.getVersionId()).stream()
                .filter(m -> table.equals(m.getTableName())).findFirst().orElseThrow();
        semanticLayerService.deleteTable(branch.getVersionId(), inBranch.getTableId(), true);

        LayerVersion newMain = mergeService.merge("tester", branch.getVersionId());

        EvalCase onNewMain = evalCaseRepository.findByVersionIdAndCaseKey(newMain.getVersionId(), test.getCaseKey())
                .orElseThrow();
        assertThat(textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(onNewMain.getId()), "goldSql"))
                .isEqualTo("SELECT COUNT(*) FROM " + table);
    }
}

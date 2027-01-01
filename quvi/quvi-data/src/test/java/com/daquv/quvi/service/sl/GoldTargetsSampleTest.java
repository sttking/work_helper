package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 미리보기 표본은 그 테이블을 참조하는 gold SQL 전부를 번호 순서대로 돌려주고(맞는 건수를 전수로
 * 보이기 위해), 질문은 보이는 앞 건에만 채운다.
 */
class GoldTargetsSampleTest extends BaseSlIntegrationTest {

    @Autowired private SemanticAccessRuleService accessService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private TextStoreService textStoreService;

    @Test
    void 맞는_gold_SQL_은_전부_돌려주고_질문은_앞_건에만_채운다() {
        Integer connectionId = dbConnectionRepository.save(DbSource.builder()
                .dbType(DbType.POSTGRESQL).connectionType(ConnectionType.JDBC)
                .host("localhost").port(5432).databaseName("orders").status("ACTIVE").build()).getId().intValue();
        Long universeId = universeIdFor(connectionId);
        LayerVersion branch = versionRepository.save(LayerVersion.builder()
                .universeId(universeId).version(1).branchName("gold-sample")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build());
        SemanticTable table = tableRepository.save(SemanticTable.builder()
                .versionId(branch.getVersionId()).universeSourceId(universeSourceIdFor(connectionId))
                .name("Orders").tableName("orders").build());

        for (int no = 1; no <= 5; no++) {
            addCase(universeId, branch.getVersionId(), no, "SELECT * FROM orders WHERE id = " + no);
        }
        addCase(universeId, branch.getVersionId(), 6, "SELECT * FROM customers");

        List<SemanticAccessRuleService.PreviewTarget> targets =
                accessService.goldTargets(table, branch.getVersionId(), 3);

        assertThat(targets).extracting(SemanticAccessRuleService.PreviewTarget::caseNo)
                .containsExactly(1, 2, 3, 4, 5);
        assertThat(targets).extracting(SemanticAccessRuleService.PreviewTarget::question)
                .containsExactly("question 1", "question 2", "question 3", "", "");
    }

    private void addCase(Long universeId, Long versionId, int no, String goldSql) {
        EvalCase tc = evalCaseRepository.saveAndFlush(EvalCase.builder()
                .universeId(universeId).versionId(versionId).displayNo(no).build());
        String id = String.valueOf(tc.getId());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, id, "goldSql", goldSql);
        textStoreService.write(TextStoreEntityType.EVAL_CASE, id, "inputQuestion", "question " + no);
    }
}

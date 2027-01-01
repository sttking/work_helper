package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 열의 테이블을 되짚지 못했으면, 그 이름의 semantic column 이 전부 같은 Notation 을 선언했을 때만
 * 표기를 맞춘다. 선언 없는 후보가 하나라도 있으면 미선언이다 — 다른 semantic table 의 동명 semantic column 이 선언했다고 해서
 * 그 열의 표기 차이를 같은 값으로 보지 않는다. 물리 테이블이 여러 semantic table 에 걸려 하나로 되짚이지 않을 때도 같다.
 *
 * Rule: SE-I76
 */
class ColumnNotationLookupTest extends BaseSlIntegrationTest {

    @Autowired private ColumnNotationLookup lookup;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;

    @Test
    void anUndeclaredSameNamedCandidateLeavesATablelessColumnUndeclared() {
        LayerVersion v = version();
        column(v, table(v, "orders", "t_orders"), "ym", "####-##");
        column(v, table(v, "budget", "t_budget"), "ym", null);

        assertThat(lookup.forVersion(v.getVersionId()).lookup(null, "ym")).isEmpty();
        assertThat(lookup.forVersion(v.getVersionId()).lookup("t_orders", "ym")).contains("####-##");
    }

    @Test
    void everyCandidateDeclaringTheSameNotationDecidesIt() {
        LayerVersion v = version();
        column(v, table(v, "orders", "t_orders"), "ym", "####-##");
        column(v, table(v, "budget", "t_budget"), "ym", "####-##");

        assertThat(lookup.forVersion(v.getVersionId()).lookup(null, "ym")).contains("####-##");
    }

    @Test
    void aTablelessColumnTakesEachTablesPhysicalColumnMatchOverItsNameMatch() {
        LayerVersion v = version();
        SemanticTable orders = table(v, "orders", "t_orders");
        column(v, orders, "order_month", "YM", "####-##");
        column(v, orders, "ym", "ym_raw", null);
        column(v, table(v, "budget", "t_budget"), "ym", "b_ym", "####-##");

        // orders 의 후보는 물리 column YM 이다 — 같은 테이블에서 name 만 맞은 ym_raw 의 미선언은 보지 않는다.
        assertThat(lookup.forVersion(v.getVersionId()).lookup(null, "ym")).contains("####-##");
    }

    @Test
    void aPhysicalTableUnderSeveralSemanticTablesIsDecidedOnlyWhenEveryCandidateAgrees() {
        LayerVersion v = version();
        column(v, table(v, "orders", "t_orders"), "ym", "####-##");
        column(v, table(v, "orders_view", "t_orders"), "ym", "####-##");
        column(v, table(v, "budget", "t_budget"), "ym", "####-##");
        column(v, table(v, "budget_view", "t_budget"), "ym", null);

        assertThat(lookup.forVersion(v.getVersionId()).lookup("t_orders", "ym")).contains("####-##");
        assertThat(lookup.forVersion(v.getVersionId()).lookup("t_budget", "ym")).isEmpty();
    }

    private LayerVersion version() {
        return versionRepository.save(LayerVersion.builder().universeId(universeIdFor(1)).version(1)
                .branchName(LayerVersion.MAIN_BRANCH_NAME).status(LayerVersionStatus.ACTIVE).build());
    }

    private SemanticTable table(LayerVersion v, String name, String tableName) {
        return tableRepository.save(SemanticTable.builder().versionId(v.getVersionId())
                .universeSourceId(universeSourceIdFor(1)).name(name).tableName(tableName).build());
    }

    private void column(LayerVersion v, SemanticTable table, String name, String notation) {
        column(v, table, name, name, notation);
    }

    private void column(LayerVersion v, SemanticTable table, String name, String physical, String notation) {
        columnRepository.save(SemanticColumn.builder().versionId(v.getVersionId()).tableId(table.getTableId())
                .name(name).column(physical).type("string").visibility(ColumnVisibility.INCLUDED)
                .notation(notation).build());
    }
}

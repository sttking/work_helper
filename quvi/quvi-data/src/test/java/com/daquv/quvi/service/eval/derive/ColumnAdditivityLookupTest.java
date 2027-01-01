package com.daquv.quvi.service.eval.derive;

import com.daquv.quvi.entity.ColumnAdditivity;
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
 * Purpose: invariant — 결과 컬럼의 후보 semantic column 이 여럿일 때 하나라도 가산성을 선언하지 않았으면 미선언이다.
 * 다른 후보의 선언이 미선언 후보를 합산 가능으로 만들지 않는다. 결과 열은 Notation 조회와 같은 입력으로 되짚인다 — pred 가 쓰는
 * semantic table·semantic column 의 이름도, gold 가 쓰는 물리 이름도 같은 semantic column 에 닿는다.
 *
 * Rule: SL-I16
 */
class ColumnAdditivityLookupTest extends BaseSlIntegrationTest {

    @Autowired private ColumnAdditivityLookup lookup;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @Autowired private SemanticColumnRepository columnRepository;

    @Test
    void anUndeclaredCandidateLeavesATablelessColumnUndeclared() {
        LayerVersion v = version();
        column(v, table(v, "orders", "t_orders"), "amount", ColumnAdditivity.ADDITIVE);
        column(v, table(v, "balances", "t_balances"), "amount", null);

        assertThat(lookup.forVersion(v.getVersionId()).lookup(null, "amount")).isEmpty();
        assertThat(lookup.forVersion(v.getVersionId()).lookup("t_orders", "amount"))
                .contains(ColumnAdditivity.ADDITIVE);
    }

    @Test
    void anUndeclaredCandidateOnTheSamePhysicalTableLeavesItUndeclared() {
        LayerVersion v = version();
        column(v, table(v, "orders", "t_orders"), "amount", ColumnAdditivity.ADDITIVE);
        column(v, table(v, "orders_view", "t_orders"), "amount", null);

        assertThat(lookup.forVersion(v.getVersionId()).lookup("t_orders", "amount")).isEmpty();
    }

    @Test
    void everyCandidateDeclaringTheSameAdditivityDecidesIt() {
        LayerVersion v = version();
        column(v, table(v, "orders", "t_orders"), "amount", ColumnAdditivity.ADDITIVE);
        column(v, table(v, "returns", "t_returns"), "amount", ColumnAdditivity.ADDITIVE);
        table(v, "customers", "t_customers");

        assertThat(lookup.forVersion(v.getVersionId()).lookup(null, "amount"))
                .contains(ColumnAdditivity.ADDITIVE);
    }

    @Test
    void semanticNamesReachTheSameColumnAsPhysicalNames() {
        LayerVersion v = version();
        column(v, table(v, "orders", "t_orders"), "order_amount", "amt", ColumnAdditivity.ADDITIVE);

        assertThat(lookup.forVersion(v.getVersionId()).lookup("orders", "order_amount"))
                .contains(ColumnAdditivity.ADDITIVE);
        assertThat(lookup.forVersion(v.getVersionId()).lookup("t_orders", "amt"))
                .contains(ColumnAdditivity.ADDITIVE);
        assertThat(lookup.forVersion(v.getVersionId()).lookup(null, "order_amount"))
                .contains(ColumnAdditivity.ADDITIVE);
    }

    private LayerVersion version() {
        return versionRepository.save(LayerVersion.builder().universeId(universeIdFor(1)).version(1)
                .branchName(LayerVersion.MAIN_BRANCH_NAME).status(LayerVersionStatus.ACTIVE).build());
    }

    private SemanticTable table(LayerVersion v, String name, String tableName) {
        return tableRepository.save(SemanticTable.builder().versionId(v.getVersionId())
                .universeSourceId(universeSourceIdFor(1)).name(name).tableName(tableName).build());
    }

    private void column(LayerVersion v, SemanticTable table, String name, ColumnAdditivity additivity) {
        column(v, table, name, name, additivity);
    }

    private void column(LayerVersion v, SemanticTable table, String name, String physical,
                        ColumnAdditivity additivity) {
        columnRepository.save(SemanticColumn.builder().versionId(v.getVersionId()).tableId(table.getTableId())
                .name(name).column(physical).type("number").visibility(ColumnVisibility.INCLUDED)
                .additivity(additivity).build());
    }
}

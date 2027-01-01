package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.ConflictCheckResult.ConflictEntry;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — main 과 Branch 가 같은 semantic table 의 같은 field 를 다른 값으로 고치면 conflict 다. fork 뒤 한쪽에만
 * 다른 schema 의 동명 테이블이 생겨 그쪽 diff 의 entryKey 가 database·schema 로 한정돼도 같은 항목은 서로를 만난다. conflict 의
 * entryKey 는 화면과 해소가 쓰는 Branch 쪽 것이다.
 *
 * Rule: SV-C5
 */
class ConflictGateCrowdedOnOneSideTest extends BaseSlIntegrationTest {

    private static final String TABLE = "orders";

    @Autowired private SlMergeCheckService mergeCheckService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @PersistenceContext private EntityManager em;

    @Test
    void aSameTableEditMeetsItselfWhenOnlyMainGainedASameNamedTableInAnotherSchema() {
        LayerVersion base = version(1, "main", LayerVersionStatus.MERGED, null);
        LayerVersion main = version(2, "main", LayerVersionStatus.ACTIVE, null);
        LayerVersion branch = version(3, "feature", LayerVersionStatus.ACTIVE, base.getVersionId());
        table(base, "sales_orders", "s1", "주문");
        table(main, "sales_orders", "s1", "주문 — main");
        table(main, "hr_orders", "s2", "인사 발령");
        table(branch, "sales_orders", "s1", "주문 — branch");
        em.flush();
        em.clear();

        ConflictCheckResult result = mergeCheckService.doCheckConflicts(branch, main);

        List<ConflictEntry> tables = result.getConflicts().stream()
                .filter(c -> c.getCategory() == DiffCategory.TABLE).toList();
        assertThat(tables).singleElement().satisfies(c -> {
            assertThat(c.getConflictingFields()).contains("description");
            assertThat(result.getBranchDiff().getEntries())
                    .anyMatch(e -> c.getEntryKey().equals(e.getEntryKey()));
        });
    }

    private LayerVersion version(int v, String branchName, LayerVersionStatus status, Long sourceVersionId) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1)).version(v).branchName(branchName)
                .status(status).sourceVersionId(sourceVersionId).build());
    }

    private void table(LayerVersion version, String name, String schema, String description) {
        tableRepository.save(SemanticTable.builder()
                .versionId(version.getVersionId()).universeSourceId(universeSourceIdFor(1))
                .name(name).tableName(TABLE).schemaName(schema).description(description).build());
    }
}

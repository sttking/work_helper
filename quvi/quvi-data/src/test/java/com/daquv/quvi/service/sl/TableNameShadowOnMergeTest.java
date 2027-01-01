package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — <b>merge·rebase·되돌리기가 들여오는 semantic table 도 다른 semantic table 의 이름을 가릴 수 없다</b>
 * (논리 이름이 남의 물리 이름과, 남의 논리 이름이 제 물리 이름과 같을 수 없다). 두 Branch 가 각자 겹치지 않게 저장한 것도
 * 합치면 겹치고, 그 겹침이 main 에 서면 물리 이름으로 쓴 SQL 이 조용히 다른 semantic table 로 풀린다.
 *
 * Rule: SL-I5
 */
@DisplayName("diff 가 들여오는 semantic table 은 대상 version 의 다른 semantic table 이름을 가릴 수 없다")
class TableNameShadowOnMergeTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionDiffService diffService;
    @Autowired private SlVersionDiffApplyService applyService;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private SemanticTableRepository tableRepository;
    @PersistenceContext private EntityManager em;

    private LayerVersion version(int v, String branchName) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1))
                .version(v).branchName(branchName)
                .status(LayerVersionStatus.ACTIVE).build());
    }

    private void table(Long versionId, String name, String tableName) {
        tableRepository.save(SemanticTable.builder()
                .versionId(versionId).universeSourceId(universeSourceIdFor(1))
                .name(name).tableName(tableName).build());
    }

    @Test
    @DisplayName("Branch 가 들인 Physical Table 의 이름을 대상 version 의 다른 semantic table 이 이름으로 쓰면 거절한다")
    void addedTable_physicalNameShadowedByTargetName_rejected() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        table(branch.getVersionId(), "매출", "SALES");
        table(target.getVersionId(), "sales", "TB_SALES_SUMMARY");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("TB_SALES_SUMMARY");
    }

    @Test
    @DisplayName("Branch 가 semantic table 이름을 대상 version 의 다른 semantic table 의 Physical Table 이름으로 바꾸면 거절한다")
    void renamedTable_toTargetPhysicalName_rejected() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        table(base.getVersionId(), "summary", "TB_SALES_SUMMARY");
        table(branch.getVersionId(), "sales", "TB_SALES_SUMMARY");
        table(target.getVersionId(), "summary", "TB_SALES_SUMMARY");
        table(target.getVersionId(), "매출", "SALES");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatThrownBy(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("'SALES'");
    }

    @Test
    @DisplayName("이름을 비워 Physical Table 이름을 쓰는 semantic table 끼리는 겹침이 아니다")
    void fallbackNames_applied() {
        LayerVersion base = version(1, "main");
        LayerVersion branch = version(2, "branch");
        LayerVersion target = version(3, "main-new");
        table(branch.getVersionId(), "SALES", "SALES");
        table(target.getVersionId(), "TB_SALES_SUMMARY", "TB_SALES_SUMMARY");
        em.flush();
        em.clear();

        SlDiffResult diff = diffService.diffVersions(base.getVersionId(), branch.getVersionId());

        assertThatCode(() -> applyService.applyDiff(diff, target.getVersionId(), branch.getVersionId()))
                .doesNotThrowAnyException();
    }
}

package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: refactor-safety — Branch 목록의 status 는 쉼표로 여럿을 받아 그 상태의 Branch 만 돌려준다.
 * 모든 admin 화면에 서는 Branch 고르는 줄이 이것으로 MERGED·CLOSED 이력을 받지 않는다.
 */
class BranchListStatusFilterTest extends BaseSlIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private LayerVersionRepository versionRepository;

    @Test
    void severalStatusesListOnlyTheBranchesInThem() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion working = versionService.createBranchForUniverse(universeId, "working", "b", "tester");
        LayerVersion underReview = versionService.createBranchForUniverse(universeId, "under-review", "b", "tester");
        underReview.openPullRequest("PR", null, "tester", LocalDateTime.now());
        versionRepository.save(underReview);
        LayerVersion closed = versionService.createBranchForUniverse(universeId, "closed", "b", "tester");
        versionService.closeBranch(closed.getVersionId(), "tester");

        List<LayerVersion> live = versionService.listBranchesForUniverse(universeId, "ACTIVE, pr_open").getBranches();

        assertThat(live).extracting(LayerVersion::getBranchName)
                .containsExactlyInAnyOrder(working.getBranchName(), underReview.getBranchName());
        assertThat(versionService.listBranchesForUniverse(universeId, null).getBranches())
                .extracting(LayerVersion::getBranchName).contains(closed.getBranchName());
    }

    @Test
    void aSnapshotAmongSeveralStatusesIsStillRefused() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");

        assertThatThrownBy(() -> versionService.listBranchesForUniverse(universeId, "ACTIVE,SNAPSHOT"))
                .isInstanceOf(BusinessException.class);
    }
}

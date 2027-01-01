package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-10-14: 살아 있는 Branch 가 갈라져 나온 main 커밋을 지울 수 있었고, 그 Branch 의 merge 는
 * 기준을 현재 main 으로 바꿔 충돌 검사 없이 통과했다.
 *
 * <p>잠그는 주장: 살아 있는 Branch 가 갈라져 나온 version 은 지울 수 없고, 기준이 이미 없는 Branch 는 merge 되지 않는다.
 * 옛 main 커밋끼리 이어진 사슬은 삭제를 막지 않는다 — 막으면 이력을 영영 정리할 수 없다. Branch 는 다른 Branch 에서 갈라지지 않는다 —
 * 그 Branch 가 merge 되면 정의 데이터가 지워져, 행은 남은 채 기준이 비어 버린다.
 *
 * Rule: SV-I20
 */
class ForkBaseOfLiveBranchTest extends BaseUniverseIntegrationTest {

    private static final Integer DB_CONN_ID = 1;

    @Autowired private SlVersionService versionService;
    @Autowired private SlMergeService mergeService;
    @Autowired private SlBranchService branchService;
    @Autowired private SlVersionDeletionService deletionService;

    @Test
    void theMainCommitALiveBranchForkedFromCannotBeDeleted() {
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion forkPoint = versionService.createVersionForUniverse(universeId, "init");
        LayerVersion work = versionService.createBranchForUniverse(universeId, "work", "b", "tester");
        mergeAnother(universeId, "other");

        assertThatThrownBy(() -> versionService.deleteVersion(forkPoint.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(work.getBranchName());
        assertThat(versionService.findVersionById(forkPoint.getVersionId())).isPresent();
    }

    @Test
    void anOldMainCommitThatOnlyLaterMainCommitsPointAtCanBeDeleted() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion old = mergeAnother(universeId, "first");
        branchService.advanceMain(universeId, "seed", "system");

        versionService.deleteVersion(old.getVersionId());

        assertThat(versionService.findVersionById(old.getVersionId())).isEmpty();
    }

    @Test
    void aBranchWhoseForkPointIsGoneIsNotMerged() {
        Long universeId = universeIdFor(DB_CONN_ID);
        LayerVersion forkPoint = versionService.createVersionForUniverse(universeId, "init");
        LayerVersion work = versionService.createBranchForUniverse(universeId, "work", "b", "tester");
        LayerVersion mainBefore = mergeAnother(universeId, "other");
        // 이 가드가 생기기 전에 지워진 기준 — 해체 경로는 가드를 거치지 않는다.
        deletionService.deleteVersionForTeardown(forkPoint.getVersionId());

        assertThatThrownBy(() -> mergeService.merge("tester", work.getVersionId()))
                .isInstanceOf(BusinessException.class);
        assertThat(versionService.getMainVersionForUniverse(universeId).getVersionId())
                .isEqualTo(mainBefore.getVersionId());
    }

    @Test
    void aBranchIsNotForkedFromAnotherBranch() {
        Long universeId = universeIdFor(DB_CONN_ID);
        versionService.createVersionForUniverse(universeId, "init");
        LayerVersion parent = versionService.createBranchForUniverse(universeId, "parent", "b", "tester");

        assertThatThrownBy(() -> versionService.createBranchForUniverse(universeId, "child", "b", "tester",
                parent.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining(parent.getBranchName());
        assertThat(versionService.listBranchesForUniverse(universeId, "ACTIVE").getBranches())
                .extracting(LayerVersion::getBranchName)
                .doesNotContain("child");
    }

    private LayerVersion mergeAnother(Long universeId, String name) {
        return mergeService.merge("tester",
                versionService.createBranchForUniverse(universeId, name, "b", "tester").getVersionId());
    }
}

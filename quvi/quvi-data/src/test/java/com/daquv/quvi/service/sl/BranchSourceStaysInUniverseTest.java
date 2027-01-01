package com.daquv.quvi.service.sl;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Branch 는 자기 Universe 의 version 에서만 갈라진다. 다른 Universe 의 versionId 를 원천으로 주면 그
 * Universe 의 Semantic Layer·context 가 넘어오는 대신, 없는 version 과 같은 거절로 끝난다.
 */
@DisplayName("Branch 의 원천 version 은 같은 Universe 의 것이어야 한다")
class BranchSourceStaysInUniverseTest extends BaseSlIntegrationTest {

    @Autowired private SlVersionService versionService;

    @Test
    void aVersionOfAnotherUniverseIsRefusedAsNotFound() {
        Long mine = universeIdFor(1);
        Long theirs = universeIdFor(2);
        versionService.createVersionForUniverse(mine, "main");
        LayerVersion theirMain = versionService.createVersionForUniverse(theirs, "main");

        assertThatThrownBy(() -> versionService.createBranchForUniverse(mine, "steal", "m", "tester",
                theirMain.getVersionId()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Source version not found");
    }

    @Test
    void aVersionOfTheSameUniverseIsAccepted() {
        Long mine = universeIdFor(1);
        LayerVersion main = versionService.createVersionForUniverse(mine, "main");

        LayerVersion branch = versionService.createBranchForUniverse(mine, "fork", "m", "tester",
                main.getVersionId());

        assertThat(branch.getSourceVersionId()).isEqualTo(main.getVersionId());
    }
}

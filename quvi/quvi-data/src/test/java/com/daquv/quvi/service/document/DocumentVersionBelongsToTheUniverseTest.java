package com.daquv.quvi.service.document;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.BaseSlIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Document 의 항목은 그 Universe 의 version 에만 붙는다. 대화가 고정한 Branch 와 사람이 화면에서 바꾼 Universe 가
 * 갈리면 다른 Universe 의 항목이 그 Branch 에 붙어 merge 로 남의 main 에 들어갔다 — 다른 Universe 의 version 은 거절된다.
 */
class DocumentVersionBelongsToTheUniverseTest extends BaseSlIntegrationTest {

    @Autowired private DocumentVersions versions;
    @Autowired private LayerVersionRepository versionRepository;

    @Test
    void aBranchOfAnotherUniverseIsRefused() {
        Long a = universeIdFor(1);
        Long b = universeIdFor(2);
        Long branchOfA = versionRepository.save(LayerVersion.builder().universeId(a).version(1).branchName("docs-a")
                .status(LayerVersionStatus.ACTIVE).createdBy("tester").build()).getVersionId();

        assertThat(versions.resolve(a, branchOfA)).isEqualTo(branchOfA);
        assertThatThrownBy(() -> versions.resolve(b, branchOfA)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("Universe");
    }
}

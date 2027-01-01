package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseUniverseIntegrationTest;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.service.sl.branch.PrSelectionMatcher;

/**
 * Purpose: invariant — PR 선택 대조가 지문 완전 일치만 남기며 무효가 된 선택을 든 열린 PR 은 기동 때 취소된다: 지문 없는
 * 행이나 소스 한정이 붙기 전 형식의 semantic table·semantic column·Access Rule 키를 든 PR 은 다시 편집할 수 있는 branch 로
 * 돌아가고 선택이 지워진다. 지금 형식의 선택만 든 열린 PR 과, 열리지 않은 branch 에 남은 선택은 그대로 둔다.
 *
 * Rule: SV-I9
 */
class PrSelectionTransitionCloseTest extends BaseUniverseIntegrationTest {

    @Autowired private PrSelectionTransitionClose migration;
    @Autowired private LayerVersionRepository versionRepository;
    @Autowired private PrSelectedEntryRepository prSelectedEntryRepository;
    @PersistenceContext private EntityManager entityManager;

    private Long branch(int version, LayerVersionStatus status) {
        return versionRepository.save(LayerVersion.builder()
                .universeId(universeIdFor(1)).version(version).branchName("transition-" + version)
                .status(status).build()).getVersionId();
    }

    private void select(Long versionId, String key, boolean fingerprinted) {
        prSelectedEntryRepository.save(PrSelectedEntry.builder().versionId(versionId).entryKey(key)
                .entryKeyHash(fingerprinted ? PrSelectionMatcher.tokenOf(key) : null).build());
    }

    @Test
    void openPrsWhoseSelectionCanNoLongerMatchAreCancelled_andOthersAreLeftAlone() {
        Long unfingerprinted = branch(901, LayerVersionStatus.PR_OPEN);
        select(unfingerprinted, "table:3:orders", true);
        select(unfingerprinted, "expression:SUM(amount)", false);
        Long sourceless = branch(902, LayerVersionStatus.PR_OPEN);
        select(sourceless, "column:orders.amount", true);
        Long current = branch(903, LayerVersionStatus.PR_OPEN);
        select(current, "table:3:orders", true);
        select(current, "rls:3:db.schema:orders", true);
        select(current, "expression:SUM(amount)", true);
        Long closed = branch(904, LayerVersionStatus.CLOSED);
        select(closed, "table:orders", true);
        entityManager.flush();

        migration.run(null);
        // 배포에서는 PR 마다 트랜잭션이 커밋된다 — 테스트 트랜잭션 안이라 남은 삭제를 비우기 전에 내린다.
        entityManager.flush();
        entityManager.clear();

        assertThat(versionRepository.findById(unfingerprinted).orElseThrow().getStatus())
                .isEqualTo(LayerVersionStatus.ACTIVE);
        assertThat(prSelectedEntryRepository.findByVersionId(unfingerprinted)).isEmpty();
        assertThat(versionRepository.findById(sourceless).orElseThrow().getStatus())
                .isEqualTo(LayerVersionStatus.ACTIVE);
        assertThat(prSelectedEntryRepository.findByVersionId(sourceless)).isEmpty();

        assertThat(versionRepository.findById(current).orElseThrow().getStatus())
                .isEqualTo(LayerVersionStatus.PR_OPEN);
        assertThat(prSelectedEntryRepository.findByVersionId(current)).hasSize(3);
        assertThat(versionRepository.findById(closed).orElseThrow().getStatus())
                .isEqualTo(LayerVersionStatus.CLOSED);
        assertThat(prSelectedEntryRepository.findByVersionId(closed)).hasSize(1);
    }
}

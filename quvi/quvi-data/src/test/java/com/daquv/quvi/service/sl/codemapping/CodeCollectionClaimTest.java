package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.repository.CodeCollectionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 자동 수집 한 회차는 한 번만 잡힌다. 여러 instance 가 같은 마지막 수집 시각을 보고 같은 회차를
 * 잡으려 하면 하나만 이긴다 — 둘이 같이 돌면 같은 수집 한 벌을 지우고 채우는 두 트랜잭션이 엇갈려 값이 두 벌 남는다.
 *
 * Rule: CM-I21
 */
class CodeCollectionClaimTest extends BaseIntegrationTest {

    @Autowired private CodeCollectionRepository repository;

    private Long collection(LocalDateTime lastCollectedAt) {
        return repository.saveAndFlush(CodeCollection.builder()
                .universeId(1L).queryFingerprint("fp-" + System.nanoTime())
                .lastCollectedAt(lastCollectedAt).build()).getId();
    }

    @Test
    @DisplayName("한 번도 수집하지 않은 수집 한 벌 — 첫 claim 만 이긴다")
    void firstClaimWinsOnce() {
        Long id = collection(null);
        LocalDateTime now = LocalDateTime.of(2026, 10, 16, 3, 0);

        assertThat(repository.claimFirst(id, now)).isEqualTo(1);
        assertThat(repository.claimFirst(id, now)).isZero();
    }

    @Test
    @DisplayName("같은 마지막 수집 시각을 본 두 claim — 하나만 이기고, 진 쪽은 그 사이 옮겨진 시각을 본다")
    void claimAfterIsCompareAndSet() {
        LocalDateTime seen = LocalDateTime.of(2026, 10, 15, 3, 0, 5);
        Long id = collection(seen);
        LocalDateTime now = LocalDateTime.of(2026, 10, 16, 3, 0);

        assertThat(repository.claimAfter(id, seen, now)).isEqualTo(1);
        assertThat(repository.claimAfter(id, seen, now.plusSeconds(1))).isZero();
        assertThat(repository.findById(id).orElseThrow().getLastCollectedAt()).isEqualTo(now);
    }
}

package com.daquv.quvi.service.branchcontext;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.QuviBotBranchPointer;
import com.daquv.quvi.repository.QuviBotBranchPointerRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 계정은 한 Universe 에 콘솔 대화 채널의 Branch 포인터를 하나만 갖는다. 다시 고르거나 활동하면 그 하나가
 * 마지막 Branch 와 시각으로 바뀌고, 다른 Universe 의 포인터는 따로 산다. 해제하면 남지 않는다.
 *
 * Rule: SV-A9
 */
class QuviBotBranchPointerStoreTest extends BaseIntegrationTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 26, 9, 0);

    @Autowired private QuviBotBranchPointerStore store;
    @Autowired private QuviBotBranchPointerRepository repository;

    @Test
    void theLastChoiceAndTimeReplaceTheOnePointerOfThatUniverse() {
        store.point("bp_user1", 7L, 501L, T0);
        store.point("bp_user1", 7L, 502L, T0.plusMinutes(10));
        store.point("bp_user1", 7L, 502L, T0.plusMinutes(20));
        store.point("bp_user1", 8L, 601L, T0);

        assertThat(repository.findByUserId("bp_user1")).hasSize(2);
        QuviBotBranchPointer pointer = store.load("bp_user1", 7L).orElseThrow();
        assertThat(pointer.getVersionId()).isEqualTo(502L);
        assertThat(pointer.getTouchedAt()).isEqualTo(T0.plusMinutes(20));
        assertThat(store.load("bp_user1", 8L).orElseThrow().getVersionId()).isEqualTo(601L);
    }

    @Test
    void aClearedPointerIsGoneAndTheOtherUniverseKeepsItsOwn() {
        store.point("bp_user2", 7L, 501L, T0);
        store.point("bp_user2", 8L, 601L, T0);

        store.clear("bp_user2", 7L);

        assertThat(store.load("bp_user2", 7L)).isEmpty();
        assertThat(store.load("bp_user2", 8L)).isPresent();
    }
}

package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.repository.LayerVersionRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — branch 에 쓴 시각은 그 쓰기가 커밋된 뒤에만 찍히고, 최근에 찍혔으면 다시 찍지 않으며, 찍지
 *          못해도 쓰기를 실패시키지 않는다.
 *
 *          커밋 전에 찍으면 되돌려진 쓰기가 방치 판정을 미루고, 아직 커밋되지 않은 행(방금 판 branch)과 부딪쳐 기다린다.
 *
 * Rule: SV-I25
 */
@DisplayName("branch 마지막 변경 시각 — 커밋된 뒤에만, 솎아서, 실패해도 쓰기를 막지 않고")
class SlBranchActivityTest {

    private static final Long VERSION_ID = 42L;

    private LayerVersionRepository repository;
    private SlBranchActivity activity;

    @BeforeEach
    void setUp() {
        repository = mock(LayerVersionRepository.class);
        PlatformTransactionManager manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        activity = new SlBranchActivity(repository, manager);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static LayerVersion branch(LocalDateTime lastModifiedAt) {
        LayerVersion version = LayerVersion.builder().branchName("tester/x").status(LayerVersionStatus.ACTIVE).build();
        ReflectionTestUtils.setField(version, "versionId", VERSION_ID);
        ReflectionTestUtils.setField(version, "lastModifiedAt", lastModifiedAt);
        return version;
    }

    @Test
    @DisplayName("트랜잭션 안에서는 커밋되기 전에 찍지 않고, 커밋된 뒤에 찍는다")
    void insideTransaction_stampsOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();

        activity.touch(branch(null));

        verifyNoInteractions(repository);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(repository).touchLastModified(eq(VERSION_ID), any(), any());
    }

    @Test
    @DisplayName("쓰기가 되돌려지면(커밋되지 않으면) 찍지 않는다")
    void rolledBackWrite_isNotStamped() {
        TransactionSynchronizationManager.initSynchronization();

        activity.touch(branch(null));
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verify(repository, never()).touchLastModified(any(), any(), any());
    }

    @Test
    @DisplayName("트랜잭션 밖의 쓰기는 바로 찍는다")
    void outsideTransaction_stampsImmediately() {
        activity.touch(branch(null));

        verify(repository).touchLastModified(eq(VERSION_ID), any(), any());
    }

    @Test
    @DisplayName("최근에 찍혔으면 트랜잭션도 열지 않고 다시 찍지 않는다")
    void recentlyStamped_isSkipped() {
        activity.touch(branch(LocalDateTime.now().minusMinutes(1)));

        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("찍지 못해도 쓰기를 실패시키지 않는다")
    void stampFailure_doesNotFailTheWrite() {
        doThrow(new IllegalStateException("db down")).when(repository).touchLastModified(any(), any(), any());

        assertThatCode(() -> activity.touch(branch(null))).doesNotThrowAnyException();
    }
}

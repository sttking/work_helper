package com.daquv.quvi.service.guardrail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService;
import com.daquv.quvi.service.scheduler.NamedLock;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — 이 instance 의 호출 경로는 커밋되지 않은 정책을 집행하지 않는다. 정책을 쓰다 트랜잭션이 롤백돼도
 * 캐시가 쓰려던 모드·규칙을 들고 있지 않고, 커밋한 뒤에는 커밋 전에 시작한 읽기가 옛 정책을 캐시에 다시 들이지 못한다.
 */
class GuardrailPolicyCacheTest {

    private final AtomicReference<String> committed = new AtomicReference<>();
    private final AtomicReference<String> pending = new AtomicReference<>();
    private final AtomicBoolean commitDuringNextRead = new AtomicBoolean();
    private GuardrailPolicyService policy;

    @BeforeEach
    void setUp() {
        TextStoreService store = mock(TextStoreService.class);
        when(store.read(eq(TextStoreEntityType.GUARDRAIL), any(), any())).thenAnswer(inv -> {
            String seen = committed.get();
            if (commitDuringNextRead.getAndSet(false)) finish(TransactionSynchronization.STATUS_COMMITTED);
            return seen;
        });
        doAnswer(inv -> {
            pending.set(inv.getArgument(3));
            return null;
        }).when(store).write(eq(TextStoreEntityType.GUARDRAIL), any(), any(), any());
        policy = new GuardrailPolicyService(store, new ObjectMapper(), mock(CheckpointVersionService.class),
                mock(NamedLock.class));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void finish(int status) {
        if (status == TransactionSynchronization.STATUS_COMMITTED) committed.set(pending.get());
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCompletion(status);
        }
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void aRolledBackModeSwitchIsNotEnforcedFromTheCache() {
        assertThat(policy.current(null).mode()).isEqualTo(GuardrailPolicyService.Mode.MONITOR);

        policy.setMode(null, GuardrailPolicyService.Mode.ENFORCE);
        finish(TransactionSynchronization.STATUS_ROLLED_BACK);

        assertThat(policy.current(null).mode()).isEqualTo(GuardrailPolicyService.Mode.MONITOR);
    }

    @Test
    void aReaderThatCachedTheOldPolicyMidTransactionSeesTheCommittedOneAfterCommit() {
        policy.setMode(null, GuardrailPolicyService.Mode.ENFORCE);
        // 다른 스레드의 읽기 — 커밋 전이라 옛 값(없음 = Monitor)이 들어온다.
        assertThat(policy.current(null).mode()).isEqualTo(GuardrailPolicyService.Mode.MONITOR);

        finish(TransactionSynchronization.STATUS_COMMITTED);

        assertThat(policy.current(null).mode()).isEqualTo(GuardrailPolicyService.Mode.ENFORCE);
    }

    @Test
    void aLoadThatStartedBeforeTheCommitDoesNotRefillTheCacheWithTheOldPolicy() {
        policy.setMode(null, GuardrailPolicyService.Mode.ENFORCE);
        // 호출 경로의 읽기가 커밋 전에 시작해 커밋 뒤에 끝난다 — 그 호출은 옛 값(없음 = Monitor)을 본다.
        commitDuringNextRead.set(true);
        assertThat(policy.current(null).mode()).isEqualTo(GuardrailPolicyService.Mode.MONITOR);

        assertThat(policy.current(null).mode()).isEqualTo(GuardrailPolicyService.Mode.ENFORCE);
    }
}

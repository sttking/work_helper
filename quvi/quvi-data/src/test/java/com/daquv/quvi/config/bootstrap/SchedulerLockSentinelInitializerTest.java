package com.daquv.quvi.config.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.repository.QueryGuardSchedulerLockRepository;

/**
 * Purpose: incident — 2026-10-23 확인: Liquibase 없이 baseline 으로 설치한 배포에는 배경 작업 락의 sentinel 행이
 * 없다(changeset 의 insert 가 RAN 표시로 건너뛰어진다). 그래서 배경 작업의 single-flight 가 경고만 남기고
 * 꺼지고 Query Guard 정기 cycle 은 매번 예외로 멈췄다.
 *
 * <p>여기서 잠그는 주장들:
 * <ul>
 *   <li>sentinel 행이 하나도 없는 DB 에서도 기동이 끝나면 배경 작업의 행이 서고, Query Guard 가 켜진 배포면 Query Guard 행도 선다.</li>
 *   <li>이미 선 행은 건드리지 않는다 — 다른 인스턴스가 쥔 lease 가 재기동으로 지워지지 않는다.</li>
 *   <li>"없음" 을 본 뒤 넣기 전에 다른 인스턴스가 행을 넣고 lease 까지 잡아도, 늦은 쪽의 넣기가 그 lease 를 덮지 않는다.</li>
 * </ul>
 */
class SchedulerLockSentinelInitializerTest extends BaseIntegrationTest {

    @Autowired private SchedulerLockSentinelInitializer initializer;
    @Autowired private SchedulerLockRepository noteLockRepository;
    @Autowired private ObjectProvider<QueryGuardSchedulerLockRepository> queryGuardLockRepository;

    @Test
    void installWithoutSentinels_getsThemAfterBoot() {
        QueryGuardSchedulerLockRepository queryGuard = queryGuardLockRepository.getIfAvailable();
        noteLockRepository.deleteAllInBatch();
        if (queryGuard != null) queryGuard.deleteAllInBatch();

        initializer.run(null);

        assertThat(noteLockRepository.acquire(SchedulerLock.LOCK_DOCUMENT_INDEX)).isPresent();
        if (queryGuard != null) assertThat(queryGuard.acquire()).isPresent();
    }

    @Test
    void existingSentinel_keepsItsLease() {
        initializer.run(null);
        LocalDateTime leasedUntil = LocalDateTime.now().plusMinutes(10).withNano(0);
        SchedulerLock prospector = noteLockRepository.acquire(SchedulerLock.LOCK_PROSPECTOR).orElseThrow();
        prospector.setOwnerInstance("instance-b");
        prospector.setLeasedUntil(leasedUntil);
        noteLockRepository.saveAndFlush(prospector);

        initializer.run(null);

        SchedulerLock after = noteLockRepository.acquire(SchedulerLock.LOCK_PROSPECTOR).orElseThrow();
        assertThat(after.getOwnerInstance()).isEqualTo("instance-b");
        assertThat(after.getLeasedUntil()).isEqualTo(leasedUntil);
    }

    @Test
    void rowThatAppearsAfterTheExistenceCheck_keepsItsLease() {
        initializer.run(null);
        LocalDateTime leasedUntil = LocalDateTime.now().plusMinutes(10).withNano(0);
        SchedulerLock prospector = noteLockRepository.acquire(SchedulerLock.LOCK_PROSPECTOR).orElseThrow();
        prospector.setOwnerInstance("instance-a");
        prospector.setLeasedUntil(leasedUntil);
        noteLockRepository.saveAndFlush(prospector);
        // 늦게 뜬 인스턴스는 "없음" 을 본 뒤에 넣는다 — 그 사이 먼저 뜬 쪽이 행을 넣고 lease 를 잡았다.
        SchedulerLockRepository sawNoRow = mock(SchedulerLockRepository.class);
        when(sawNoRow.existsById(anyLong())).thenReturn(false);
        when(sawNoRow.insertSentinel(anyLong(), anyString())).thenAnswer(inv ->
                noteLockRepository.insertSentinel(inv.getArgument(0), inv.getArgument(1)));
        @SuppressWarnings("unchecked")
        ObjectProvider<QueryGuardSchedulerLockRepository> noQueryGuard = mock(ObjectProvider.class);

        new SchedulerLockSentinelInitializer(sawNoRow, noQueryGuard).run(null);

        SchedulerLock after = noteLockRepository.acquire(SchedulerLock.LOCK_PROSPECTOR).orElseThrow();
        assertThat(after.getOwnerInstance()).isEqualTo("instance-a");
        assertThat(after.getLeasedUntil()).isEqualTo(leasedUntil);
    }
}

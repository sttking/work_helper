package com.daquv.quvi.service.scheduler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

import org.springframework.transaction.PlatformTransactionManager;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.SchedulerLockRepository;

/**
 * invariant: 옛 lock table 쪽 lease 만료 판정은 JVM 기본 존(TZ)과 무관하게 {@code Asia/Seoul} 벽시계 기준이다 — 롤링 배포 동안 그 행을
 * 함께 보는 옛 인스턴스가 같은 기준으로 쓰고 읽는다. 기본 존을 바꾸므로 다른 테스트와 겹치지 않게 격리한다.
 */
@Isolated
class SchedulerLockServiceZoneTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final TimeZone originalZone = TimeZone.getDefault();
    private final SchedulerLockRepository repository = mock(SchedulerLockRepository.class);
    private final LeaseService leases = mock(LeaseService.class);
    private final InstanceIdProvider instance = mock(InstanceIdProvider.class);
    private final SchedulerLockService service = new SchedulerLockService(leases, repository, instance,
            mock(PlatformTransactionManager.class));

    @BeforeEach
    void useFarAwayDefaultZone() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
        when(instance.bootId()).thenReturn("b1");
        when(leases.tryAcquire(anyString(), any(), anyLong())).thenReturn(true);
        when(leases.tryRenew(anyString(), any(), anyLong())).thenReturn(true);
    }

    @AfterEach
    void restoreDefaultZone() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    void expiredLeaseInSeoulClockIsTakenOverEvenWhenJvmZoneIsBehind() {
        SchedulerLock lock = SchedulerLock.builder().lockId(1L).lockName("x")
                .ownerInstance("dead").leasedUntil(LocalDateTime.now(SEOUL).minusSeconds(30)).build();
        when(repository.acquire(anyString())).thenReturn(Optional.of(lock));

        assertThat(service.tryAcquire("x", "me", 60)).isTrue();
        assertThat(lock.getOwnerInstance()).isEqualTo("b1/me");
    }

    @Test
    void validLeaseInSeoulClockIsRespectedEvenWhenJvmZoneIsAhead() {
        TimeZone.setDefault(TimeZone.getTimeZone("Pacific/Kiritimati"));
        SchedulerLock lock = SchedulerLock.builder().lockId(1L).lockName("x")
                .ownerInstance("live").leasedUntil(LocalDateTime.now(SEOUL).plusSeconds(30)).build();
        when(repository.acquire(anyString())).thenReturn(Optional.of(lock));

        assertThat(service.tryAcquire("x", "me", 60)).isFalse();
        assertThat(lock.getOwnerInstance()).isEqualTo("live");
    }

    @Test
    void renewWritesLeaseInSeoulClock() {
        SchedulerLock lock = SchedulerLock.builder().lockId(1L).lockName("x").ownerInstance("b1/me").build();
        when(repository.acquire(anyString())).thenReturn(Optional.of(lock));

        assertThat(service.tryRenew("x", "me", 60)).isTrue();
        assertThat(lock.getLeasedUntil())
                .isBetween(LocalDateTime.now(SEOUL).plusSeconds(55), LocalDateTime.now(SEOUL).plusSeconds(65));
    }
}

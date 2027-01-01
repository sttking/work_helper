package com.daquv.quvi.service.scheduler;

import java.time.LocalDateTime;
import java.time.ZoneId;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.SchedulerLockRepository;
import com.daquv.quvi.util.ProductZone;

import lombok.extern.slf4j.Slf4j;

/**
 * 배경 작업 멀티인스턴스 single-flight 코디네이터 — 이름 하나에 lease 를 건다. 무거운 작업(LLM agent·본문 스캔)은 lease 를 잡은 뒤
 * 트랜잭션 밖에서 돈다. 점유 인스턴스가 죽어도 lease 가 만료되면 다음 tick 에 다른 인스턴스가 이어받는다.
 *
 * <p><b>lease 길이는 호출자가 정한다</b>: 작업마다 소요 시간의 성격이 달라서다. GC 처럼 소요에 상한이
 * 있는 작업은 고정 lease 하나로 충분하지만, Prospector 처럼 읽을 turn 수 × LLM 왕복이라 상한이 없는 작업은
 * "정상 소요를 넉넉히 덮는" 상수를 고를 수 없다 — 길면 크래시 후 인계가 늦고 짧으면 살아있는 소유자를
 * 죽은 걸로 오판한다. 후자는 lease 를 <b>작업 항목 하나</b>만 덮게 짧게 두고 항목마다 {@link #tryRenew}
 * 로 미루는 쪽을 택한다(사이클 길이와 크래시 검출 시간의 분리).
 *
 * <p><b>옮기는 중</b>: 정본은 {@link LeaseService}({@code quvi_lease}, 소유자 = instance id + boot id, DB 시각)다. 롤링 배포 동안
 * 옛 인스턴스는 {@link SchedulerLock} 의 행만 보므로 새 인스턴스는 둘 다 잡는다 — 옛 것을 먼저, 새 것을 다음에. 옛 table 의 행은
 * 옛 인스턴스가 읽는 형태(JVM 시계의 {@code Asia/Seoul} 시각, owner 문자열 비교)를 그대로 따른다. 옛 table 이 걷히면 그 절반을 지운다.
 */
@Slf4j
@Service
public class SchedulerLockService {

    // 옛 table 의 leased_until 은 옛 인스턴스가 이 존으로 쓰고 읽는다 — 바꾸면 롤링 배포 중 서로의 만료를 어긋나게 읽는다.
    private static final ZoneId LEGACY_ZONE = ProductZone.ZONE;
    // 옛 table 의 owner_instance 폭.
    private static final int LEGACY_OWNER_MAX = 255;

    private final LeaseService leases;
    private final SchedulerLockRepository legacyRepository;
    private final InstanceIdProvider instance;
    private final TransactionTemplate transaction;

    public SchedulerLockService(LeaseService leases, SchedulerLockRepository legacyRepository,
                                InstanceIdProvider instance, PlatformTransactionManager transactionManager) {
        this.leases = leases;
        this.legacyRepository = legacyRepository;
        this.instance = instance;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** 유효 lease 가 이미 있으면(다른 인스턴스 실행 중) false. 성공하면 이 인스턴스가 {@code leaseSeconds} 동안 쥔다. */
    public boolean tryAcquire(String lockName, String instanceId, long leaseSeconds) {
        LeaseService.Owner owner = owner(instanceId);
        if (!Boolean.TRUE.equals(transaction.execute(s -> legacyAcquire(lockName, owner, leaseSeconds)))) {
            return false;
        }
        boolean acquired;
        try {
            acquired = leases.tryAcquire(lockName, owner, leaseSeconds);
        } catch (RuntimeException e) {
            transaction.executeWithoutResult(s -> legacyRelease(lockName, owner));
            throw e;
        }
        if (!acquired) {
            transaction.executeWithoutResult(s -> legacyRelease(lockName, owner));
        }
        return acquired;
    }

    /**
     * 점유 중 lease 연장 + 소유권 확인. 작업 항목 하나를 시작하기 전에 호출한다.
     *
     * <p><b>fencing</b>: false 면 lease 를 잃었다(만료돼 다른 인스턴스가 인계했음). 호출자는 이때 <b>사이클을 중단해야 한다</b> — 계속
     * 돌면 인계한 인스턴스와 같은 대상을 동시에 건드려 중복 LLM 호출·중복 escalate 가 난다. 소유권을 되찾으려 하지 않는 것이 중요하다.
     */
    public boolean tryRenew(String lockName, String instanceId, long leaseSeconds) {
        LeaseService.Owner owner = owner(instanceId);
        if (!leases.tryRenew(lockName, owner, leaseSeconds)) {
            return false;
        }
        return Boolean.TRUE.equals(transaction.execute(s -> legacyRenew(lockName, owner, leaseSeconds)));
    }

    /** 작업 종료 후 자기 lease 해제. lease 만료로 이미 다른 인스턴스가 인계했으면 건드리지 않는다. */
    public void release(String lockName, String instanceId) {
        LeaseService.Owner owner = owner(instanceId);
        try {
            transaction.executeWithoutResult(s -> legacyRelease(lockName, owner));
        } finally {
            leases.release(lockName, owner);
        }
    }

    private LeaseService.Owner owner(String instanceId) {
        return new LeaseService.Owner(instanceId, instance.bootId());
    }

    // 옛 인스턴스는 owner 를 자기 instance id 와 견준다 — boot id 를 앞에 둬 같은 instance id 의 옛 process 가 이 lease 를 자기 것으로
    // 읽지 않게 한다.
    private static String legacyOwner(LeaseService.Owner owner) {
        String s = owner.bootId() + "/" + owner.instanceId();
        return s.length() <= LEGACY_OWNER_MAX ? s : s.substring(0, LEGACY_OWNER_MAX);
    }

    private boolean legacyAcquire(String lockName, LeaseService.Owner owner, long leaseSeconds) {
        SchedulerLock lock = legacyRepository.acquire(lockName).orElse(null);
        if (lock == null) {
            return true; // 옛 행이 없으면 그것을 보는 옛 인스턴스도 가드 없이 돈다 — 막을 상대가 없다.
        }
        LocalDateTime now = LocalDateTime.now(LEGACY_ZONE);
        if (lock.getLeasedUntil() != null && lock.getLeasedUntil().isAfter(now)) {
            return false;
        }
        lock.setOwnerInstance(legacyOwner(owner));
        lock.setLeasedUntil(now.plusSeconds(leaseSeconds));
        legacyRepository.save(lock);
        return true;
    }

    private boolean legacyRenew(String lockName, LeaseService.Owner owner, long leaseSeconds) {
        SchedulerLock lock = legacyRepository.acquire(lockName).orElse(null);
        if (lock == null) {
            return true;
        }
        if (!legacyOwner(owner).equals(lock.getOwnerInstance())) {
            log.warn("[scheduler-lock] 옛 lease 를 잃음 — lock_name={}, 현재 소유자={}, 만료 시각={}",
                    lockName, lock.getOwnerInstance(), lock.getLeasedUntil());
            return false;
        }
        lock.setLeasedUntil(LocalDateTime.now(LEGACY_ZONE).plusSeconds(leaseSeconds));
        legacyRepository.save(lock);
        return true;
    }

    private void legacyRelease(String lockName, LeaseService.Owner owner) {
        SchedulerLock lock = legacyRepository.acquire(lockName).orElse(null);
        if (lock != null && legacyOwner(owner).equals(lock.getOwnerInstance())) {
            lock.setOwnerInstance(null);
            lock.setLeasedUntil(null);
            legacyRepository.save(lock);
        }
    }
}

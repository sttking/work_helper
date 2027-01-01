package com.daquv.quvi.service.scheduler;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.repository.LeaseRepository;

import lombok.extern.slf4j.Slf4j;

/**
 * 키 하나에 거는 lease 와 울타리 — {@code quvi_lease}. 행은 키로 필요할 때 생기고, lease 는 놓으면 지운다.
 *
 * <p>가져가기는 한 문장이 판정한다: 만료된 행의 조건부 UPDATE 이거나, 행이 없을 때의 INSERT(기본키 충돌이면 진다). 앞의 존재 확인은
 * 어느 문장을 낼지 고를 뿐 승패를 정하지 않는다. lease 문장마다 자기 트랜잭션이다 — 호출자의 트랜잭션 안에서 INSERT 가 충돌하면
 * PostgreSQL 은 그 트랜잭션 전체를 무른다.
 */
@Slf4j
@Service
public class LeaseService implements WorkHeldHere {

    /** 소유자 — 같은 instance id 를 나눠 쓰는 두 process 도 boot id 로 갈린다. */
    public record Owner(String instanceId, String bootId) {
    }

    // 놓지 못하고 죽은 소유자의 행을 이만큼 만료가 지난 뒤에 지운다 — 바로 지우면 만료 직후 늦게 온 연장이 아무도 가져가지 않은
    // 자기 lease 를 잃는다.
    private static final long SWEEP_GRACE_SECONDS = 3600;

    private final LeaseRepository repository;
    private final InstanceIdProvider instance;
    private final TransactionTemplate own;

    public LeaseService(LeaseRepository repository, InstanceIdProvider instance,
                        PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.instance = instance;
        this.own = new TransactionTemplate(transactionManager);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public Owner self() {
        return new Owner(instance.get(), instance.bootId());
    }

    /** 유효한 lease 가 있으면(이 소유자의 것이어도) false. */
    public boolean tryAcquire(String key, Owner owner, long seconds) {
        Integer taken = own.execute(s -> repository.takeExpired(key, owner.instanceId(), owner.bootId(), seconds));
        if (taken != null && taken == 1) {
            // 놓으면 행이 지워지므로 만료된 행이 있었다는 것은 소유자가 놓지 못했다는 뜻이다 — 죽었거나 lease 보다 오래 돌고 있다. 뒤의
            // 경우면 둘이 겹쳐 돌므로 중복 실행을 추적할 단서는 이 줄뿐이다.
            log.warn("[lease] 만료된 lease 를 이어받음 — key={}, 새 소유자={}/{}", key, owner.instanceId(), owner.bootId());
            return true;
        }
        if (Boolean.TRUE.equals(own.execute(s -> repository.existsById(key)))) {
            return false;
        }
        try {
            own.executeWithoutResult(s -> repository.insertHeld(key, owner.instanceId(), owner.bootId(), seconds));
            return true;
        } catch (DataIntegrityViolationException raced) {
            return false;
        }
    }

    /** 만료되지 않은 lease 가 있는가 — 누가 쥐었든 묻는다. */
    public boolean isHeld(String key) {
        return Boolean.TRUE.equals(own.execute(s -> repository.countHeld(key) > 0));
    }

    /** 이 소유자가 만료되지 않은 lease 를 쥐고 있는가. */
    public boolean isHeldBy(String key, Owner owner) {
        return Boolean.TRUE.equals(own.execute(s ->
                repository.countHeldBy(key, owner.instanceId(), owner.bootId()) > 0));
    }

    /** 이 process 가 지금 lease 를 쥐고 도는 일의 수. */
    @Override
    public long heldHere() {
        Long held = own.execute(s -> repository.countHeldByOwner(instance.get(), instance.bootId()));
        return held == null ? 0 : held;
    }

    /** false 면 lease 를 잃었다 — 호출자는 하던 일을 멈춘다(다른 소유자가 같은 대상을 이미 처리 중이다). */
    public boolean tryRenew(String key, Owner owner, long seconds) {
        Integer renewed = own.execute(s -> repository.renew(key, owner.instanceId(), owner.bootId(), seconds));
        if (renewed != null && renewed == 1) {
            return true;
        }
        log.warn("[lease] lease 를 잃음 — key={}, 이 소유자={}/{}", key, owner.instanceId(), owner.bootId());
        return false;
    }

    /** 이 소유자의 lease 만 놓는다 — 이미 다른 소유자가 이어받았으면 그대로 둔다. */
    public void release(String key, Owner owner) {
        own.executeWithoutResult(s -> repository.release(key, owner.instanceId(), owner.bootId()));
    }

    /**
     * 호출 트랜잭션이 끝날 때까지 이 키의 행을 잠근다 — 같은 키의 다른 울타리는 그동안 기다린다. 트랜잭션의 첫 조회로 불러야 그 뒤
     * 읽기가 잠금 뒤의 최신본이다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void fence(String key) {
        // 행은 잠그기 전에 따로 만든다 — 없는 행을 먼저 잠그면 MySQL·MSSQL 은 빈 자리를 잠가, 따로 연 INSERT 가 이 트랜잭션을 기다리고
        // 이쪽은 그 INSERT 가 끝나기를 기다린다.
        if (!Boolean.TRUE.equals(own.execute(s -> repository.existsById(key)))) {
            try {
                own.executeWithoutResult(s -> repository.insertFence(key));
            } catch (DataIntegrityViolationException raced) {
                // 다른 인스턴스가 먼저 만들었다 — 아래에서 그 행을 잠근다.
            }
        }
        if (repository.lockFence(key).isEmpty()) {
            log.warn("[lease] 울타리 행(key={})을 만들지 못했다 — 인스턴스 사이 직렬화 없이 진행", key);
        }
    }

    /** 놓지 못하고 죽은 소유자의 lease 를 지운다. 만료 시각의 범위 하나로 지우는 한 문장이다. */
    public int sweep() {
        Integer removed = own.execute(s -> repository.deleteExpiredBefore(SWEEP_GRACE_SECONDS));
        return removed == null ? 0 : removed;
    }

    // 모든 인스턴스가 돈다 — 같은 범위를 지우는 한 문장이라 겹쳐도 해가 없고, lease 를 잡을 만큼의 일이 아니다.
    @Scheduled(initialDelayString = "${quvi.lease.sweep-ms:600000}", fixedDelayString = "${quvi.lease.sweep-ms:600000}")
    public void scheduledSweep() {
        try {
            int removed = sweep();
            if (removed > 0) {
                log.info("[lease] 놓이지 않고 만료된 lease {}개를 지웠다", removed);
            }
        } catch (RuntimeException e) {
            log.warn("[lease] 만료 lease 정리 실패 — 다음 차례에 다시: {}", e.toString());
        }
    }
}

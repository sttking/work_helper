package com.daquv.quviagent.coordination;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import lombok.extern.slf4j.Slf4j;

/**
 * 키 하나에 거는 lease — 한 번만 돌아야 하는 일의 보유자를 하나로 한다. 행은 키로 필요할 때 생기고 놓으면 지운다.
 *
 * <p>가져가기는 한 문장이 판정한다: 만료된 행의 조건부 UPDATE 이거나, 행이 없을 때의 INSERT(기본키 충돌이면 진다). 보유자는
 * {@link AgentInstance} 쌍이라 같은 이름으로 다시 뜬 프로세스는 이전 boot 의 lease 를 늘리거나 놓지 못한다. 문장마다 자기
 * 트랜잭션이다 — 호출자의 트랜잭션 안에서 INSERT 가 충돌하면 PostgreSQL 은 그 트랜잭션 전체를 무른다.
 */
@Slf4j
public final class LeaseService {

    // 놓지 못하고 죽은 보유자의 행을 이만큼 만료가 지난 뒤에 지운다 — 바로 지우면 만료 직후 늦게 온 연장이 아무도 가져가지 않은
    // 자기 lease 를 잃는다.
    private static final long SWEEP_GRACE_SECONDS = 3600;

    private final QuringLeaseRepository repository;
    private final AgentInstance self;
    private final TransactionTemplate own;

    public LeaseService(QuringLeaseRepository repository, AgentInstance self,
                        PlatformTransactionManager transactionManager) {
        this.repository = repository;
        this.self = self;
        this.own = new TransactionTemplate(transactionManager);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 유효한 lease 가 있으면(이 보유자의 것이어도) false. */
    public boolean tryAcquire(String key, long seconds) {
        Integer taken = own.execute(s -> repository.takeExpired(key, self.instanceId(), self.bootId(), seconds));
        if (taken != null && taken == 1) {
            // 놓으면 행이 지워지므로 만료된 행이 있었다는 것은 보유자가 놓지 못했다는 뜻이다 — 죽었거나 lease 보다 오래 돌고 있다.
            log.warn("[lease] 만료된 lease 를 이어받음 — key={}, 새 보유자={}/{}", key, self.instanceId(), self.bootId());
            return true;
        }
        if (Boolean.TRUE.equals(own.execute(s -> repository.countKey(key) > 0))) {
            return false;
        }
        try {
            own.executeWithoutResult(s -> repository.insertHeld(key, self.instanceId(), self.bootId(), seconds));
            return true;
        } catch (DataIntegrityViolationException raced) {
            return false;
        }
    }

    /** 이 보유자가 만료되지 않은 lease 를 쥐고 있는가. */
    public boolean isHeldBySelf(String key) {
        return Boolean.TRUE.equals(own.execute(s ->
                repository.countHeldBy(key, self.instanceId(), self.bootId()) > 0));
    }

    /** false 면 lease 를 잃었다 — 호출자는 하던 일을 멈춘다(다른 보유자가 같은 일을 이미 하고 있다). */
    public boolean tryRenew(String key, long seconds) {
        Integer renewed = own.execute(s -> repository.renew(key, self.instanceId(), self.bootId(), seconds));
        if (renewed != null && renewed == 1) {
            return true;
        }
        log.warn("[lease] lease 를 잃음 — key={}, 이 보유자={}/{}", key, self.instanceId(), self.bootId());
        return false;
    }

    /** 이 보유자의 lease 만 놓는다 — 이미 다른 보유자가 이어받았으면 그대로 둔다. */
    public void release(String key) {
        own.executeWithoutResult(s -> repository.release(key, self.instanceId(), self.bootId()));
    }

    /**
     * 누가 쥐었든 지운다 — 도는 일이 아니라 "이미 했다"는 표시로 잡아 둔 키에만 쓴다. 그 표시는 잡은 프로세스가 사라진 뒤에도 남고, 표시의
     * 까닭이 사라진 것을 다른 인스턴스가 볼 수 있다.
     */
    public void clear(String key) {
        own.executeWithoutResult(s -> repository.deleteKey(key));
    }

    /**
     * lease 를 쥔 하나만 {@code work} 를 돈다 — 못 쥐면 돌지 않고 false. 일이 던져도 lease 는 놓는다.
     */
    public boolean runExclusive(String key, long seconds, Runnable work) {
        if (!tryAcquire(key, seconds)) {
            return false;
        }
        try {
            work.run();
        } finally {
            release(key);
        }
        return true;
    }

    /** 놓지 못하고 죽은 보유자의 lease 를 지운다. 만료 시각의 범위 하나로 지우는 한 문장이다. */
    public int sweepExpired() {
        Integer removed = own.execute(s -> repository.deleteExpiredBefore(SWEEP_GRACE_SECONDS));
        return removed == null ? 0 : removed;
    }
}

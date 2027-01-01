package com.daquv.quvi.service.scheduler;

import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.repository.SchedulerLockRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * 읽고-다시-쓰는 칸을 instance 사이에서 한 줄로 세우는 울타리 — 이름 하나의 행을 잠근 트랜잭션 안에서 본문을 돌리고, commit 과
 * 함께 놓는다. lease 는 쓰지 않는다.
 *
 * <p>계약: 본문은 짧아야 한다(text_store 읽기·판정·쓰기). 발송·turn 열기·조건 SQL 처럼 오래 걸리는 일을 넣으면 그 이름에 서는
 * 배포 전체의 쓰기가 그동안 멈춘다. 본문 안의 text_store 쓰기는 이 트랜잭션에 합류하므로 lock 을 놓는 순간 이미 commit 돼 있다.
 *
 * <p><b>옮기는 중</b>: 롤링 배포 동안 옛 인스턴스는 {@link SchedulerLock} 의 행만 잠그므로 옛 행을 먼저, {@code quvi_lease} 의 행을
 * 다음에 잠근다. 순서를 바꾸면 옛 행만 잡는 옛 인스턴스와는 엇갈리지 않아도, 둘 다 잡는 새 인스턴스끼리 교착할 수 있다.
 */
@Slf4j
@Component
public class NamedLock {

    private final SchedulerLockRepository legacyRepository;
    private final LeaseService leases;
    private final TransactionTemplate transaction;

    public NamedLock(SchedulerLockRepository legacyRepository, LeaseService leases,
                     PlatformTransactionManager transactionManager) {
        this.legacyRepository = legacyRepository;
        this.leases = leases;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public <T> T inLock(String lockName, Supplier<T> body) {
        return transaction.execute(status -> {
            fence(lockName);
            return body.get();
        });
    }

    public void inLock(String lockName, Runnable body) {
        inLock(lockName, () -> {
            body.run();
            return null;
        });
    }

    /** 호출 트랜잭션이 끝날 때까지 이 이름을 잠근다. 트랜잭션의 첫 조회로 불러야 그 뒤 읽기가 잠금 뒤의 최신본이다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void fence(String lockName) {
        if (legacyRepository.acquire(lockName).isEmpty()) {
            // 기동이 옛 행을 채우므로 여기 오면 기동 전이다 — 옛 행만 보는 인스턴스도 그 사이 울타리 없이 간다.
            log.debug("[named-lock] 옛 sentinel 행(lock_name={}) 없음", lockName);
        }
        leases.fence(lockName);
    }
}

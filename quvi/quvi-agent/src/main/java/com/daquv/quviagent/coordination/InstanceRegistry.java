package com.daquv.quviagent.coordination;

import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * 살아 있는 agent 프로세스의 목록. heartbeat 마다 자기 행의 {@code seen_at} 을 DB 시각으로 늘린다. 한도 넘게 늦은 프로세스는
 * 죽은 것이고, 그 프로세스가 소유한 턴·확인은 스윕이 소유자 쌍으로 거둔다.
 *
 * <p>계약: 살아 있는지는 (instance id, boot id) 쌍으로 묻는다 — 같은 이름으로 다시 뜬 프로세스가 살아 있어도 이전 boot 는 죽은
 * 것이다. 행을 지우는 것은 정상 종료({@link #leave})와 스윕({@link #deleteStale})뿐이다.
 */
@Slf4j
public final class InstanceRegistry {

    private final QuringInstanceRepository repository;
    private final AgentInstance self;
    private final TransactionTemplate transaction;
    private final long staleSeconds;
    private final String address;
    private final InstanceEntry entry;
    private final Runnable stop;
    private final AtomicInteger rejoins = new AtomicInteger();
    private volatile long live = 1;
    // beatOnce 안에서만 쓴다(synchronized).
    private boolean joined;

    public InstanceRegistry(QuringInstanceRepository repository, AgentInstance self,
                            PlatformTransactionManager transactionManager, long staleMs) {
        this(repository, self, transactionManager, staleMs, null, null, () -> { });
    }

    /**
     * @param address 다른 인스턴스가 이 프로세스를 부르는 주소. 인스턴스가 하나면 null
     * @param entry   행이 없거나 한도를 넘겼을 때 다시 적는 문. null 이면 기준을 보지 않고 적는다
     * @param stop    도는 중에 문이 거절하면 프로세스를 끝낸다
     */
    InstanceRegistry(QuringInstanceRepository repository, AgentInstance self, PlatformTransactionManager transactionManager,
                     long staleMs, String address, InstanceEntry entry, Runnable stop) {
        this.address = address;
        this.entry = entry == null ? this::enterUnchecked : entry;
        this.stop = stop;
        this.repository = repository;
        this.self = self;
        this.transaction = new TransactionTemplate(transactionManager);
        this.staleSeconds = Math.max(1, staleMs / 1000);
    }

    public AgentInstance self() {
        return self;
    }

    /** heartbeat 가 늦었다고 보는 한도(초). */
    public long staleSeconds() {
        return staleSeconds;
    }

    /** 마지막 heartbeat 때 살아 있던 프로세스 수(이 프로세스 포함). */
    public long liveCount() {
        return live;
    }

    /** 이 프로세스의 행이 지워졌다가 다시 적힌 횟수 — 늘었으면 그 사이 다른 인스턴스가 이 프로세스의 소유 기록을 거뒀을 수 있다. */
    public int rejoins() {
        return rejoins.get();
    }

    public boolean isLive(String instanceId, String bootId) {
        return Boolean.TRUE.equals(transaction.execute(s -> repository.countLiveOne(instanceId, bootId, staleSeconds) > 0));
    }

    /** 기동 직후 첫 heartbeat 를 기다리지 않고 적는다 — 이 프로세스가 연 턴의 소유자가 이미 살아 있는 것으로 보이게. */
    @PostConstruct
    public synchronized void join() {
        try {
            beatOnce();
        } catch (Refused e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("[instance] 첫 생존 기록 실패 — 다음 heartbeat 에 다시: {}", e.toString());
        }
    }

    @Scheduled(fixedDelayString = "${quvi.agent.coordination.heartbeat-ms:15000}")
    public void heartbeat() {
        try {
            beatOnce();
        } catch (Refused e) {
            log.error("[instance] {}", e.getMessage());
            stop.run();
        } catch (RuntimeException e) {
            log.warn("[instance] heartbeat 실패 — 다음 차례에 다시: {}", e.toString());
        }
    }

    private InstanceEntry.Answer enterUnchecked(String at) {
        Integer refreshed = transaction.execute(s -> repository.join(self.instanceId(), self.bootId(), at));
        if (refreshed != null && refreshed > 0) {
            return InstanceEntry.Answer.REFRESHED;
        }
        try {
            transaction.executeWithoutResult(s -> repository.insert(self.instanceId(), self.bootId(), at));
        } catch (DataIntegrityViolationException raced) {
            // 같은 쌍은 이 프로세스뿐이다 — 앞 문장과 이 insert 사이에 다른 스레드가 적었다.
        }
        return InstanceEntry.Answer.ADDED;
    }

    synchronized void beatOnce() {
        Integer touched = joined ? transaction.execute(s -> repository.touch(self.instanceId(), self.bootId(), staleSeconds)) : null;
        if (touched == null || touched == 0) {
            // 행이 없거나 한도를 넘긴 동안 이 프로세스는 세어지지 않았다 — 그 사이 저장된 시각이 옮겨졌을 수 있다.
            InstanceEntry.Answer answer = entry.enter(address);
            if (answer == InstanceEntry.Answer.REFUSED) {
                throw new Refused();
            }
            if (joined && answer == InstanceEntry.Answer.ADDED) {
                // 늦은 heartbeat 를 다른 인스턴스가 죽음으로 읽고 이 프로세스의 소유 기록을 거뒀을 수 있다.
                log.warn("[instance] 생존 기록이 지워져 있었다 — 다시 적는다 (instance={}, boot={})",
                        self.instanceId(), self.bootId());
                rejoins.incrementAndGet();
            }
        }
        joined = true;
        Long count = transaction.execute(s -> repository.countLive(staleSeconds));
        long now = count == null ? 1 : Math.max(1, count);
        if ((now > 1) != (live > 1)) {
            log.info("[instance] 살아 있는 프로세스 {}대", now);
        }
        live = now;
    }

    /** 한도 넘게 늦은 프로세스의 행을 지운다 — 범위 하나로 지우는 한 문장이라 여럿이 불러도 같은 결과다. */
    public int deleteStale() {
        Integer removed = transaction.execute(s -> repository.deleteStale(staleSeconds));
        return removed == null ? 0 : removed;
    }

    /** 정상 종료 — 남은 인스턴스가 한도를 기다리지 않고 바로 이 프로세스를 빼고 센다. */
    @PreDestroy
    public void leave() {
        // 다른 인스턴스가 있으면 줄을 남겨 한도 뒤에 거두게 한다. 여기는 프로세스가 끝나기 전이라 턴의 스레드가 아직 돌 수 있고, 줄을
        // 지우면 다른 쪽이 그 턴을 곧바로 이어 열어 같은 일을 둘이 한다.
        if (address != null) {
            return;
        }
        try {
            transaction.executeWithoutResult(s -> repository.deleteOne(self.instanceId(), self.bootId()));
        } catch (RuntimeException e) {
            log.warn("[instance] 종료 시 생존 기록 삭제 실패 — 스윕이 한도 뒤에 거둔다: {}", e.toString());
        }
    }

    /** 이 프로세스가 아는 기준으로는 더 읽고 쓸 수 없다. */
    static final class Refused extends IllegalStateException {

        Refused() {
            super("Another instance moved the stored times while this one was not counted as alive. It must not read or write them the"
                    + " former way; the next start reads the mark.");
        }
    }
}

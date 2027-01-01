package com.daquv.quvi.agent.common;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.daquv.quvi.util.CancelScope;

import lombok.extern.slf4j.Slf4j;

/**
 * Transport-agnostic 취소 레지스트리 — agent 실행을 식별자(workflowId / WS sessionId)로 취소한다.
 *
 * <p>WS·REST·wire 어느 채널이든 동일하게 {@link #cancel(String)} 한 곳으로 수렴하고, 실제
 * 실행 컴포넌트는 {@code state.getCancellationCheck()} (= {@code () -> isCancelled(workflowId)})
 * 를 매 iteration 경계에서 확인해 협조적으로 중단하고, 경계를 기다리면 안 되는 것(진행 중인 LLM 호출)은
 * {@link #onCancel} 으로 걸어 취소 순간에 끊는다. 동시 cancel 을 단일 소유권 레지스트리로 추적한다는 규칙을
 * agent 전반으로 일반화한 것.
 *
 * <h3>키 모델</h3>
 * 하나의 취소({@link CancelScope})를 여러 키가 공유할 수 있다. WS sessionId 는 연결
 * 시점에 알지만 workflowId 는 서버가 실행 중 발급하므로(chat·report), {@link #alias(String, String)}
 * 로 sessionId → workflowId 를 같은 플래그에 잇는다. nl2sql direct 처럼 workflowId 를 처음부터
 * 아는 경로는 alias 없이 workflowId 로 바로 {@link #cancel}/{@link #isCancelled} 한다.
 *
 * <p>{@link #cancel}/{@link #alias} 는 엔트리를 lazily 생성하므로 사전 register 가 필수는 아니다 —
 * disconnect 가 첫 progress 이벤트(alias)보다 먼저 와도, 이후 alias 가 이미 cancel 된 플래그에
 * 연결되어 일관성이 유지된다.
 *
 * <h3>수명</h3>
 * 정상 경로의 회수는 {@link #remove} 다 — 실행이 종단에 닿으면 그 키를 지운다. 그런데 lazily
 * 생성되는 특성상 <b>지울 주체가 없는 엔트리</b>가 생긴다: 이미 죽은 고아 turn 을 취소한 경우처럼
 * 종단 처리가 영영 돌지 않는 키다. 프로세스 수명 동안 단조 증가하므로 {@link #evictOlderThan} 이
 * 두 번째 그물이 된다.
 */
@Slf4j
@Component
public class AgentCancellationRegistry {

    /**
     * 회수 상한. 정상 키는 종단에서 {@link #remove} 되므로 이 값이 걷는 것은 잊힌 키뿐이다.
     *
     * <p>함정: turn 최대 수명보다 넉넉해야 한다. 짧게 잡으면 <b>아직 도는 실행</b>의 엔트리가
     * 걷히고, 그 전에 들어온 취소 요청이 함께 잊혀 중단이 안 먹는다.
     */
    public static final long FORGOTTEN_KEY_MAX_AGE_MS = Duration.ofHours(1).toMillis();

    private final ConcurrentHashMap<String, Flag> byKey = new ConcurrentHashMap<>();

    private final Clock clock;

    @Autowired
    public AgentCancellationRegistry() {
        this(Clock.systemUTC());
    }

    AgentCancellationRegistry(Clock clock) {
        this.clock = clock;
    }

    /** 키 하나를 등록(또는 기존 취소 반환). 협조 체크가 isCancelled 만 쓰면 호출 불필요. */
    public CancelScope register(String key) {
        if (key == null) return new CancelScope();
        return scopeOf(key);
    }

    /** {@code newKey} 를 {@code existingKey} 와 같은 취소에 연결한다 (sessionId → workflowId). */
    public void alias(String existingKey, String newKey) {
        if (existingKey == null || newKey == null || existingKey.equals(newKey)) return;
        CancelScope scope = scopeOf(existingKey);
        Flag previous = byKey.putIfAbsent(newKey, new Flag(scope, clock.millis()));
        if (previous != null && previous.scope != scope) {
            // 실행이 alias 보다 먼저 newKey 에 hook 을 걸었다(진행 중 LLM 호출 abort) — 갈아끼우면 그 hook 이 고아가 되므로
            // 두 취소를 서로 잇는다. 어느 쪽을 취소해도 둘 다 취소된다(한 취소를 공유하는 것과 같다).
            scope.onCancel(previous.scope::cancel);
            previous.scope.onCancel(scope::cancel);
        }
    }

    /** 키로 취소를 요청한다. 엔트리가 없으면 생성 후 취소 — 이후 isCancelled/alias 가 이 값을 본다. */
    public boolean cancel(String key) {
        if (key == null) return false;
        if (scopeOf(key).cancel()) {
            log.info("agent 취소 요청: key={}", key);
        }
        return true;
    }

    /** 협조 체크용 — 해당 키가 취소되었는지. */
    public boolean isCancelled(String key) {
        if (key == null) return false;
        Flag flag = byKey.get(key);
        return flag != null && flag.scope.isCancelled();
    }

    /**
     * {@code key} 가 취소되는 순간 발화할 일 — 이미 취소됐으면 바로 돈다. 실행이 끝나면 반환 핸들을 닫는다.
     *
     * <p>함정: 실행 도중 이 키를 {@link #remove} 하면 그 뒤의 {@link #cancel} 은 새 엔트리에 떨어져 여기 건 일이 돌지
     * 않는다 — remove 는 실행 종단에서만 한다.
     */
    public CancelScope.Registration onCancel(String key, Runnable action) {
        if (key == null) return () -> { };
        return scopeOf(key).onCancel(action);
    }

    private CancelScope scopeOf(String key) {
        return byKey.computeIfAbsent(key, k -> new Flag(new CancelScope(), clock.millis())).scope;
    }

    /** 완료/만료 시 키 정리. 같은 플래그를 공유하는 다른 alias 는 개별 remove 전까지 유지된다. */
    public void remove(String key) {
        if (key != null) byKey.remove(key);
    }

    /**
     * {@code maxAgeMs} 보다 오래된 엔트리를 걷는다 ({@code TurnMemoryEvictionScheduler} 소관).
     *
     * @return 걷어낸 엔트리 수
     */
    public int evictOlderThan(long maxAgeMs) {
        long cutoff = clock.millis() - maxAgeMs;
        int removed = 0;
        Iterator<Map.Entry<String, Flag>> it = byKey.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().createdAtMs < cutoff) {
                it.remove();
                removed++;
            }
        }
        return removed;
    }

    /** 진단용 — 현재 보유 키 수. */
    public int size() {
        return byKey.size();
    }

    /**
     * 취소는 alias 로 공유되지만 <b>생성 시각은 키마다</b> 갖는다 — 나중에 이어붙은 alias 가
     * 원본 키의 나이를 물려받으면 붙자마자 회수 대상이 된다.
     */
    private static final class Flag {
        private final CancelScope scope;
        private final long createdAtMs;

        private Flag(CancelScope scope, long createdAtMs) {
            this.scope = scope;
            this.createdAtMs = createdAtMs;
        }
    }
}

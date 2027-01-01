package com.daquv.quvi.service.event;

import com.daquv.quvi.service.agent.NodeConfigResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * main scope node config 캐시 무효화 listener.
 *
 * <p>{@link SemanticCacheEvents.AgentConfigChanged} 를 받아 main scope node config 캐시를 evict 한다.
 *
 * <p>{@code AFTER_COMMIT} 인 이유: pre-commit 으로 evict 하면 발행한 트랜잭션(예: merge 의 writeMain)이
 * 아직 미커밋인 사이 다른 트랜잭션의 resolve 가 옛 콘텐츠를 다시 캐싱하는 race 가 생긴다.
 * (별도 트랜잭션 phase 라 {@link SemanticCacheInvalidator} 와 분리.)
 *
 * <p>{@code fallbackExecution = true} 는 트랜잭션 밖 publish 도 무효화가 먹도록 열어둔다 — 이 게 없으면
 * 이벤트가 조용히 버려져 "publish 는 했는데 캐시는 그대로"가 된다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AgentConfigCacheInvalidator {

    private final NodeConfigResolver nodeConfigResolver;

    /**
     * 로그를 {@code info} 로, 무조건 남기는 이유: 이 캐시 문제는 "머지했는데 옛 프롬프트가 나온다"는
     * 운영 신고로만 드러나고, 그때 확인해야 하는 건 <b>이벤트가 도달했는지</b> 와 <b>몇 건을 비웠는지</b>
     * 두 가지다. {@code entries=0} 은 "비울 게 없었다"(= 그 사이 main scope resolve 가 없었다)이지 실패가
     * 아니므로 조건부로 찍으면 안 된다 — 안 찍으면 "이벤트 미도달"과 로그상 구분이 불가능해진다.
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAgentConfigChanged(SemanticCacheEvents.AgentConfigChanged event) {
        int cleared = nodeConfigResolver.evictAllCache();
        log.info("Agent config cache evicted: reason={}, entries={}", event.reason(), cleared);
    }
}

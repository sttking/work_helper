package com.daquv.quvi.service.sl.retrieval;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.daquv.quvi.service.sl.branch.MainVersionCommitted;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * merge 로 새 main 이 생기면 그 위에서 retrieval 가중치 재탐색을 한 번 돌린다. 끝나는 대로 서버가 그 Proposal 을 적용한다
 * ({@link RetrievalAutoTuneJobManager}).
 *
 * <p>merge 는 카탈로그와 gold(EvalCase cascade) 를 동시에 바꾸는 유일한 지점이라, 직전 main 에서
 * 고른 가중치가 계속 최적이라는 보장이 여기서 끊긴다. 운영자가 "지금 튜닝을 눌러야 하나" 를
 * 스스로 판단할 근거가 없어 실제로는 아무도 누르지 않았고, 그래서 트리거를 merge 에 걸었다.
 *
 * <p>{@code AFTER_COMMIT} 인 이유는 {@link MainVersionCommitted} 참고. 실패해도 merge 는 이미
 * 끝난 상태이므로 삼킨다 — 제안이 없는 것과 merge 가 실패한 것은 전혀 다른 사건이고, 여기서
 * 던지면 커밋된 merge 가 화면에 실패로 뜬다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RetrievalAutoTuneMergeTrigger {

    private final RetrievalAutoTuneJobManager jobManager;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onMainVersionCommitted(MainVersionCommitted event) {
        Long versionId = event.newMainVersionId();
        if (versionId == null) return;
        try {
            // start() 자체가 dbExecutor 로 던지고 즉시 반환한다 — 여기서 블로킹되지 않는다.
            jobManager.start(versionId, event.reason());
        } catch (Exception e) {
            log.warn("[AutoTune] merge 후 자동 튜닝 시작 실패 versionId={} reason={}",
                    versionId, e.getMessage(), e);
        }
    }
}

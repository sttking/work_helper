package com.daquv.quvi.service.sl.retrieval;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import lombok.extern.slf4j.Slf4j;

/**
 * label cache 를 {@code dbExecutor} 에서 데운다 — 라벨이 아직 없는 version 의 사용자 질문
 * 프롬프트({@link ExpressionRetrieverLoader#loadForPrompt}). 한 version 의 warm-up 은 동시에 하나만 돈다.
 *
 * <p>cold-build 가 오래 걸려(version 전체의 expression body × gold SQL 매칭) 첫 NL2SQL 요청자가
 * 이걸 떠안으면 UX 악화. warmup 실패해도 critical path 차단 없음 — lazy build 가 fallback 으로 동작.
 */
@Slf4j
@Service
public class LabelCacheWarmupTrigger {

    private final ExpressionEvalCaseLabelLoader loader;
    private final Executor dbExecutor;
    // build 중복은 label loader 가 막지만, 대기자도 executor thread 를 cold build 내내 붙잡는다 —
    // 질문마다 warm-up 을 거는 프롬프트 경로가 thread 를 그 수만큼 묶지 않게 제출을 여기서 하나로 묶는다.
    private final Map<Long, CompletableFuture<Void>> inFlight = new ConcurrentHashMap<>();

    public LabelCacheWarmupTrigger(ExpressionEvalCaseLabelLoader loader,
                                   @Qualifier("dbExecutor") Executor dbExecutor) {
        this.loader = loader;
        this.dbExecutor = dbExecutor;
    }

    /**
     * @return warm-up 이 끝나면(실패 포함) 정상 완료된다 — 예외로 끝나지 않는다. 같은 version 의 warm-up 이
     *         이미 돌고 있으면 그것을 돌려준다.
     */
    public CompletableFuture<Void> warmupAsync(Long versionId) {
        if (versionId == null) return CompletableFuture.completedFuture(null);
        CompletableFuture<Void> mine = new CompletableFuture<>();
        CompletableFuture<Void> running = inFlight.putIfAbsent(versionId, mine);
        if (running != null) return running;
        Runnable warm = () -> {
            try {
                loader.loadExpectedByEvalCaseId(versionId);
            } catch (Exception e) {
                log.warn("[LabelCacheWarmup] failed versionId={} reason={}",
                        versionId, e.toString());
            } finally {
                inFlight.remove(versionId, mine);
                mine.complete(null);
            }
        };
        try {
            dbExecutor.execute(warm);
        } catch (RejectedExecutionException e) {
            log.warn("[LabelCacheWarmup] rejected versionId={} reason={}", versionId, e.toString());
            inFlight.remove(versionId, mine);
            mine.complete(null);
        }
        return mine;
    }
}

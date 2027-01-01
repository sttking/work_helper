package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.exception.agent.AgentExceptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * safe pool 재동기가 <b>실패한 채 남아 있는 DbSource</b>. 재시도 큐이자 화면에 띄울 근거다.
 *
 * <p>왜 필요한가: 재동기는 커밋 <i>후</i>에 일어난다. 실패를 그대로 던지면 데이터는 들어갔는데 운영자
 * 화면은 실패로 뜨고(afterCommit 예외는 commit 호출자에게 전파된다), 삼키면 판정측 pool 이 조용히
 * stale 이 되어 <b>등록한 SQL 이 판정에 안 쓰이는 상태</b>가 다음 야간 resync_pool 까지 아무에게도 안
 * 보인다. 어느 쪽도 옳지 않으므로 실패를 <b>사실로 기록</b>하고 (a) 주기적으로 재시도하며 (b) 개요에
 * 표시한다.</p>
 *
 * <p>⚠️ 인스턴스 로컬·휘발성이다. 판정측 캐시 자체가 휘발이고 권위는 quvi-data 의 관계형 상태라, 재기동
 * 후에는 이 표시가 아니라 야간 resync_pool 의 전량 재동기가 정합을 회복시킨다.</p>
 */
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSafePoolSyncTracker {

    /** 실패 사실 1건 — 화면 문구가 "언제부터"와 "왜"를 같이 말할 수 있어야 한다. */
    public record Failure(LocalDateTime since, String message) {}

    private final Map<Long, Failure> failed = new ConcurrentHashMap<>();

    /**
     * 실패 기록 — 화면에 나가는 사유는 {@code incident} 와 돌려준 오류 ID 뿐이다. 예외 원문은 그 ID 를 실은 log 줄에
     * 남기는 것이 호출자의 몫이다. 이미 실패 중이면 <b>최초 시각을 유지</b>한다 — "언제부터 stale 인가"가 그 값이다.
     */
    public String markFailed(long dbConnectionId, String incident) {
        // 커밋 후 재동기는 요청 thread 에서 돌 수 있다 — 그때는 그 요청의 log 줄이 이미 싣는 ID 를 쓴다.
        String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                .orElseGet(AgentExceptions::newReferenceId);
        failed.merge(dbConnectionId, new Failure(LocalDateTime.now(), incident + " (error ID: " + errorId + ")"),
                (existing, fresh) -> new Failure(existing.since(), fresh.message()));
        return errorId;
    }

    public void markSynced(long dbConnectionId) {
        failed.remove(dbConnectionId);
    }

    /** 재시도 대상. 순회 중 갱신돼도 안전하도록 스냅샷을 낸다. */
    public List<Long> pendingConnectionIds() {
        return List.copyOf(failed.keySet());
    }

    /** 이 DbSource 의 재동기가 실패한 채인가 — null 이면 정상. */
    public Failure failureFor(long dbConnectionId) {
        return failed.get(dbConnectionId);
    }
}

package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolSource;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 판정측 safe pool 을 권위(관계형 상태)에 맞추는 재동기 — 커밋 후 예약·세대 폴링·실패 재시도를 맡는다.
 * 전이를 거는 쪽은 {@link QueryGuardSqlLifecycleService} 이고, 적재 규칙은 {@link SafePoolSource} 구현이 가진다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSafePoolResyncService {

    static final String RESYNC_FAILED = "unexpected error — the server log has the details";

    private final SimilarityService similarityService;
    // 적재 규칙을 가진 쪽(QueryGuardSqlLifecycleService)이 전이 때 이쪽을 부르므로 생성 시점에 해소하면 순환이 된다.
    private final ObjectProvider<SafePoolSource> safePoolSource;
    private final DbSourceRepository dbConnectionRepository;
    private final QueryGuardSafePoolSyncTracker safePoolSyncTracker;
    private final QueryGuardPoolGenerationService poolGeneration;

    private String dialectOf(long dbConnectionId) {
        return dbConnectionRepository.findById(dbConnectionId).map(DbSource::resolveDialect).orElse(null);
    }

    /**
     * 판정측 pool 을 이 DbSource 의 현재 SAFE 전량으로 교체한다. 실패는 <b>던지되 먼저 기록한다</b> —
     * 던지는 것은 야간 {@code resync_pool} 처럼 단계 metrics 에 결과를 남기는 호출자를 위해서고, 기록은
     * 어느 경로로 실패했든 "이 DbSource 의 판정측 pool 이 stale 하다"가 재시도·화면에 닿게 하기 위해서다.
     */
    public void resyncSafePool(long dbConnectionId) {
        // 읽기 전에 세대를 잡는다 — 읽는 사이에 올라간 세대는 다음 폴링이 다시 적재하게 둔다.
        long generation = poolGeneration.current(dbConnectionId);
        try {
            SafePoolSource source = safePoolSource.getObject();
            long labelCapMs = source.executeCapMs(dbConnectionId);
            similarityService.replaceSafePool(dbConnectionId, dialectOf(dbConnectionId), labelCapMs,
                    source.loadSafeEntries(dbConnectionId));
        } catch (RuntimeException e) {
            recordFailure(dbConnectionId, e);
            throw e;
        }
        poolGeneration.markObserved(dbConnectionId, generation);
        QueryGuardSafePoolSyncTracker.Failure recovered = safePoolSyncTracker.failureFor(dbConnectionId);
        safePoolSyncTracker.markSynced(dbConnectionId);
        if (recovered != null) {
            log.info("[Query Guard pool] safe pool 재동기 회복 connId={} — {} 부터 stale 이었다",
                    dbConnectionId, recovered.since());
        }
    }

    /**
     * 세대를 올린 뒤 이 인스턴스의 pool 을 교체한다 — 다른 인스턴스도 폴링으로 따라온다. 야간 {@code resync_pool}
     * 이 쓴다: 그 단계가 반영하는 실측값 갱신은 상태 전이를 거치지 않아 {@link #scheduleSafePoolResync} 를 타지
     * 않는다. 실패는 {@link #resyncSafePool} 처럼 던진다.
     */
    public void publishAndResyncSafePool(long dbConnectionId) {
        poolGeneration.bump(dbConnectionId);
        resyncSafePool(dbConnectionId);
    }

    /**
     * commit 후 재동기 — rollback 시 모델 쪽 집합이 stale 해지지 않도록.
     */
    public void scheduleSafePoolResync(long dbConnectionId) {
        // 세대는 pool 을 바꾸는 이 트랜잭션에서 올린다 — 커밋되면 다른 인스턴스가 폴링으로 알아챈다.
        poolGeneration.bump(dbConnectionId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { resyncSafePoolQuietly(dbConnectionId); }
            });
        } else {
            resyncSafePoolQuietly(dbConnectionId);
        }
    }

    /**
     * 라이브 실행 경로의 재동기 — 세대만 올리고 이 인스턴스의 재적재는 세대 폴링({@link #refreshStaleSafePools})에
     * 맡긴다. 판정측에 닿는 것은 커밋 후 한 폴링 주기 안이다.
     */
    public void deferSafePoolResync(long dbConnectionId) {
        // 라이브 경로는 사용자 요청 스레드다(실행 직후 recordActualOutcome). 여기서 전량 재적재(SAFE+BLOCKED 전량
        // 조회 + 항목마다 파싱·지문)를 돌리면 이미 캡만큼 느렸던 SQL 뒤에 pool 크기에 비례하는 대기가 붙는다.
        // 세대는 이 트랜잭션과 함께 커밋되므로 이 인스턴스도 다른 인스턴스처럼 스케줄러 스레드에서 따라오고,
        // 같은 연결에 연이어 걸린 변경은 한 번의 적재로 합쳐진다.
        poolGeneration.bump(dbConnectionId);
    }

    /**
     * commit 후 경로 전용 재동기 — <b>예외를 삼키되 사실로 남긴다</b>.
     *
     * <p>afterCommit 예외는 commit 호출자에게 전파되므로 그대로 던지면 <i>데이터는 들어갔는데 운영자
     * 화면은 실패</i>가 된다. 반대로 조용히 삼키면 판정측 pool 이 stale 이 되어(등록한 SQL 이 판정에
     * 안 쓰인다) 다음 야간 resync_pool 까지 아무도 모른다. 그래서 실패를 tracker 에 남겨
     * {@link #retryFailedSafePoolResyncs} 가 재시도하고 개요({@link QueryGuardSqlQueryService#summary})가 표시한다.</p>
     */
    private void resyncSafePoolQuietly(long dbConnectionId) {
        try {
            resyncSafePool(dbConnectionId);
        } catch (Exception e) {
            // 실패 사실과 log 는 resyncSafePool 이 이미 남겼다 — 여기는 삼키는 자리다.
        }
    }

    private void recordFailure(long dbConnectionId, RuntimeException e) {
        // 재시도는 resync-retry 주기마다 돈다 — 이미 실패 중인 연결까지 ERROR 를 남기면 같은 사실이 분마다 쌓인다.
        // 그래서 사유도 처음 것을 둔다: 화면의 오류 ID 가 원문을 실은 ERROR 줄을 가리켜야 한다(DEBUG 줄은 안 보인다).
        if (safePoolSyncTracker.failureFor(dbConnectionId) != null) {
            log.debug("[Query Guard pool] safe pool 재동기 재시도 실패 connId={}: {}", dbConnectionId, e.toString());
            return;
        }
        // 사유는 Query Guard 개요 화면으로 나간다 — 예외 원문(판정측 응답·SQL·내부 주소)은 아래 log 줄에만 남긴다.
        String errorId = safePoolSyncTracker.markFailed(dbConnectionId, RESYNC_FAILED);
        log.error("[Query Guard pool] safe pool 재동기 실패 connId={} errorId={} — 판정측 pool 이 stale 하다(재시도 대기)",
                dbConnectionId, errorId, e);
    }

    /** 실패한 채 남은 DbSource 의 재동기 재시도 — 스케줄러가 주기 호출. 성공하면 tracker 에서 빠진다. */
    public void retryFailedSafePoolResyncs() {
        for (Long connId : safePoolSyncTracker.pendingConnectionIds()) {
            resyncSafePoolQuietly(connId);
        }
    }

    /**
     * 다른 인스턴스가 바꾼 pool 을 따라잡는다 — 스케줄러가 주기 호출. 이 인스턴스가 pool 을 들고 있지 않은
     * 연결은 적재하지 않고 세대만 기록한다(첫 판정이 권위에서 채운다). 재동기가 실패한 채인 연결은 건너뛴다 —
     * 실패하면 세대가 따라잡히지 않아 매 폴링에 stale 로 잡히므로, 재시도는 {@link #retryFailedSafePoolResyncs}
     * 의 주기 하나가 맡는다.
     */
    public void refreshStaleSafePools() {
        poolGeneration.staleConnections().forEach((connId, generation) -> {
            if (similarityService.hasLivePool(connId)) {
                if (safePoolSyncTracker.failureFor(connId) == null) {
                    resyncSafePoolQuietly(connId);
                }
            } else {
                poolGeneration.markObserved(connId, generation);
            }
        });
    }
}

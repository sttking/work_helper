package com.daquv.quvi.service.queryguard;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import java.util.function.LongSupplier;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Bench 테스트 집합 적재의 진행 상황·중단 손잡이 보관소.
 *
 * <p><b>왜 필요한가</b>: 적재는 HTTP 요청 하나로 보이지만 실제로는 <b>항목마다</b> text_store 결합
 * 읽기가 든다. 수백 건이면 그 요청 하나로는 진행을 보여줄 수도 멈출 수도 없다.</p>
 *
 * <p><b>중단은 항목 경계에서만 일어난다.</b> 그리고 <b>중단하면 {@code replace_pool} 을 아예 보내지
 * 않는다</b>: full replace 라 중간까지 모은 것을 보내면 bank 가 반쪽으로 덮인다. 안 보내면 엔드포인트는
 * 직전 상태 그대로다.</p>
 *
 * <p>⚠️ <b>인스턴스 로컬</b> — {@link QueryGuardTrialRunRegistry} 와 같은 이유·같은 한계다. 이중화 배포에서
 * 폴링이 실행 중인 인스턴스가 아닌 쪽에 붙으면 {@link Snapshot#found()} 가 false 로 나가고, 화면은 그것을
 * <b>실패가 아니라 "진행 상황을 읽지 못함"</b> 으로 보여야 한다 — 적재 자체는 정상적으로 돌고 있다.</p>
 *
 * <p>적재는 {@code (dbConnectionId, runId)} 로 가른다 — runId 는 화면이 만든 문자열이라 서버가 유일함을 보장하지
 * 못한다. DB Source 를 키에 넣어야 Universe 게이트를 지난 폴링·중단이 그 DB Source 의 적재에만 닿는다.</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardBenchLoadRegistry {

    /** 항목별 SQL 결합 구간 — 건수가 있어 진행률이 뜻을 갖는 유일한 구간이다. */
    public static final String PHASE_PREPARE = "PREPARE";
    /** 모은 것을 엔드포인트에 밀어 넣는 구간 — 호출 1회라 건수가 없다. */
    public static final String PHASE_PUSH = "PUSH";

    private static final class Run {
        final int total;
        /** 쓰는 쪽은 적재 루프 한 스레드뿐이고 읽는 쪽(폴링)만 다른 스레드라 volatile 로 충분하다. */
        volatile int done;
        volatile String phase = PHASE_PREPARE;
        volatile String current = "";
        volatile boolean cancelled;

        Run(int total) {
            this.total = total;
        }
    }

    private final Map<String, Run> runs = new ConcurrentHashMap<>();
    /**
     * {@link #open} 보다 먼저 도착한 중단 요청.
     *
     * <p>화면은 적재 요청을 보낸 <b>직후</b>부터 버튼을 중단으로 바꾸므로, quvi-data 가 루프에 들어가기 전에
     * 중단이 도착할 수 있다. 그때 버리면 "눌렀는데 끝까지 돈다"가 된다.</p>
     */
    private final PendingCancels pendingCancel;

    public QueryGuardBenchLoadRegistry() {
        this(System::currentTimeMillis);
    }

    // 예약 TTL 을 60초 기다리지 않고 시험하려고 시계를 받는다.
    QueryGuardBenchLoadRegistry(LongSupplier nowMillis) {
        this.pendingCancel = new PendingCancels(nowMillis);
    }

    /**
     * 진행 상황 스냅샷.
     *
     * @param found false 는 <b>"이 인스턴스가 그 적재를 모른다"</b> — 아직 시작 전이거나, 이미 끝났거나,
     *              다른 인스턴스에서 돌고 있다는 뜻이지 실패가 아니다.
     */
    public record Snapshot(boolean found, int total, int done, String phase, String current,
                           boolean cancelled) {

        static Snapshot missing() {
            return new Snapshot(false, 0, 0, null, null, false);
        }
    }

    /**
     * 적재 시작 — {@link #release} 와 반드시 짝을 이뤄야 한다(finally). 같은 적재가 아직 열려 있으면 거부한다:
     * 받아 주면 앞 적재의 자리를 덮어쓰고, 먼저 끝난 쪽의 release 가 남은 쪽의 자리까지 비워 그 적재는 멈출 수도
     * 진행을 읽을 수도 없게 된다. 거부했으면 release 를 부르지 않는다(남의 자리를 비운다).
     */
    public void open(long dbConnectionId, String runId, int total) {
        if (isBlank(runId)) {
            return;
        }
        String key = key(dbConnectionId, runId);
        Run run = new Run(total);
        // ⚠️ put 이 consume 보다 먼저다 — cancel 은 예약 뒤 runs 를 다시 보므로, 이 순서여야 둘 중 하나는
        // 반드시 상대를 본다. 순서를 뒤집으면 consume 과 put 사이에 들어온 예약이 유실된다.
        if (runs.putIfAbsent(key, run) != null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이미 적재 중인 runId 입니다: " + runId);
        }
        if (pendingCancel.consume(key)) {
            run.cancelled = true;
        }
    }

    /**
     * 항목 하나를 끝냈다.
     *
     * @param current 다음에 손댈 항목의 preview(화면 문구용). null 이면 빈 문자열로 둔다.
     */
    public void step(long dbConnectionId, String runId, String current) {
        find(dbConnectionId, runId).ifPresent(run -> {
            run.done++;
            run.current = current == null ? "" : current;
        });
    }

    public void phase(long dbConnectionId, String runId, String phase) {
        find(dbConnectionId, runId).ifPresent(run -> run.phase = phase);
    }

    /** 항목 경계에서 호출자가 확인한다. runId 가 없는 호출(중단 미지원 경로)은 항상 false. */
    public boolean isCancelled(long dbConnectionId, String runId) {
        return find(dbConnectionId, runId).map(run -> run.cancelled).orElse(false);
    }

    public Snapshot snapshot(long dbConnectionId, String runId) {
        return find(dbConnectionId, runId)
                .map(run -> new Snapshot(true, run.total, run.done, run.phase, run.current, run.cancelled))
                .orElseGet(Snapshot::missing);
    }

    /**
     * 중단 요청.
     *
     * @return 이 인스턴스가 그 적재를 알고 있었는지. false 는 "예약해 뒀다"이지 "멈췄다"가 아니다 —
     *         화면이 둘을 같은 문구로 뭉치면 다른 인스턴스에서 도는 적재를 멈춘 줄 알게 된다.
     */
    public boolean cancel(long dbConnectionId, String runId) {
        if (isBlank(runId)) {
            return false;
        }
        String key = key(dbConnectionId, runId);
        Run run = runs.get(key);
        if (run != null) {
            run.cancelled = true;
            log.warn("[Query Guard bench] 적재 중단 요청 run={} ({}/{})", key, run.done, run.total);
            return true;
        }
        pendingCancel.reserve(key);
        // get 과 reserve 사이에 open 이 끝났으면 그 예약을 소비할 open 이 없다 — 한 번 더 본다.
        run = runs.get(key);
        if (run != null) {
            pendingCancel.consume(key);
            run.cancelled = true;
            log.warn("[Query Guard bench] 적재 중단 요청 run={} ({}/{})", key, run.done, run.total);
            return true;
        }
        return false;
    }

    /** 적재 종료 — 성공·실패·중단 무관. runId 가 매번 새 값이라 하나라도 남기면 단조 증가한다. */
    public void release(long dbConnectionId, String runId) {
        if (runId == null) {
            return;
        }
        String key = key(dbConnectionId, runId);
        runs.remove(key);
        pendingCancel.consume(key);
    }

    /** 없으면 {@code Optional.empty()} — 호출부마다 null 검사를 두지 않는다. */
    private Optional<Run> find(long dbConnectionId, String runId) {
        return isBlank(runId) ? Optional.empty() : Optional.ofNullable(runs.get(key(dbConnectionId, runId)));
    }

    private static String key(long dbConnectionId, String runId) {
        return dbConnectionId + ":" + runId;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}

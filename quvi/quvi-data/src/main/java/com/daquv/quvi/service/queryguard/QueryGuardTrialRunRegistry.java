package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.sql.SqlExecutor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * 실행 중인 운영자 1회 실측(trial-run)의 취소 손잡이 보관소 — 운영 화면의 "중단"이 <b>고객 DB 의
 * 쿼리를 실제로 끊게</b> 하는 유일한 경로.
 *
 * <p><b>왜 필요한가</b>: 실측 캡({@code execute_timeout_ms})은 느림 판정의 <b>비교 기준</b>이지
 * 중단 장치가 아니다. 실행을 끊는 것은 각 transport 의 timeout 인데, 그 값이 크면(또는 없으면) 운영자가
 * 화면에서 시작한 쿼리가 고객 DB 에서 한참 돈다. 브라우저 요청을 abort 해도 서버 스레드와 DB session 은
 * 그대로다 — 취소는 서버가 그 문장을 끊어야 성립한다.</p>
 *
 * <p><b>취소는 transport 의 표준 손잡이로만 한다</b>: JDBC 는 {@code Statement.cancel()}, BigQuery 는 job 취소
 * ({@link SqlExecutor.RunningQuery}). 벤더별 session kill
 * (Oracle {@code ALTER SYSTEM KILL SESSION}, PG {@code pg_cancel_backend})은 쓰지 않는다 — 벤더 종속이고
 * 권한이 필요하며, quvi 전체 read-only 원칙에 어긋나는 write 경로다(CLAUDE.md DB compatibility).</p>
 *
 * <p><b>경쟁 두 가지를 다룬다</b>:
 * <ul>
 *   <li>취소가 {@link #bind} 보다 먼저 도착 — 연결 획득·컴파일 구간에 누른 경우다. 그때는 요청을
 *       기억해 두고(pending) bind 시점에 즉시 끊는다. 안 그러면 "눌렀는데 계속 돈다"가 된다.</li>
 *   <li>실행이 끝난 뒤 취소가 도착 — {@link #release} 로 자리가 이미 비었으므로 no-op 이고, 화면에는
 *       "이미 끝났다"로 답한다.</li>
 * </ul></p>
 *
 * <p>⚠️ <b>인스턴스 로컬</b>이다. 이중화 배포에서 취소 요청이 실행 중인 인스턴스가 아닌 쪽에 붙으면
 * 끊지 못하고 {@code unknown-run} 으로 답한다 — 화면은 그 사실을 그대로 보여야 한다(끊긴 척하면
 * 운영자가 부하가 멈춘 줄 안다). 공유 상태로 올릴 만한 일이 아니다: 취소는 운영자가 보고 있는 그
 * 순간의 진단 조작이고, 실패하면 다시 누르거나 transport timeout 을 기다리면 된다.</p>
 *
 * <p>실행은 {@code (dbConnectionId, runId)} 로 가른다 — runId 는 화면이 만든 문자열이라 서버가 유일함을 보장하지
 * 못한다. DB Source 를 키에 넣어야 Universe 게이트를 지난 취소가 그 DB Source 의 실행에만 닿는다.</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardTrialRunRegistry {

    /** {@link #open} 했고 아직 {@link #release} 하지 않은 실행. */
    private final Set<String> opened = ConcurrentHashMap.newKeySet();
    /** 실행 → 실행 중 문장의 취소 손잡이. ConcurrentHashMap 은 null 값을 못 담으므로 pending 은 별 맵이다. */
    private final Map<String, SqlExecutor.RunningQuery> running = new ConcurrentHashMap<>();
    /** bind 전에 도착한 취소. bind 가 이걸 보고 즉시 끊는다. */
    private final PendingCancels pendingCancel;
    /** 실제로 끊긴 실행 — trial-run 이 SQLException 을 "취소"로 해석할 근거. */
    private final Map<String, Boolean> cancelled = new ConcurrentHashMap<>();

    public QueryGuardTrialRunRegistry() {
        this(System::currentTimeMillis);
    }

    // 예약 시계를 받는 것은 시험용이다 — 예약 직전에 bind 를 끼워 넣어 경쟁을 재현한다.
    QueryGuardTrialRunRegistry(LongSupplier nowMillis) {
        this.pendingCancel = new PendingCancels(nowMillis);
    }

    /**
     * 실행 시작 — {@link #release} 와 반드시 짝을 이뤄야 한다(finally). 같은 실행이 아직 열려 있으면 거부한다:
     * 받아 주면 앞 실행의 취소 flag 를 지우고 문장 손잡이를 덮어쓰며, 먼저 끝난 쪽의 release 가 둘의 자리를
     * 함께 비워 남은 쪽은 끊을 수 없게 된다. 거부했으면 release 를 부르지 않는다(남의 자리를 비운다).
     */
    public void open(long dbConnectionId, String runId) {
        if (runId == null || runId.isBlank()) return;
        String key = key(dbConnectionId, runId);
        if (!opened.add(key)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "이미 실행 중인 runId 입니다: " + runId);
        }
        cancelled.remove(key);
        // pending 은 비우지 않는다 — open 보다 먼저 도착한 취소도 이 실행의 것이라 bind 에서 끊어야 한다
        // (runId 가 매 실행마다 새로 만들어지고, 옛 예약은 release 와 만료가 치운다).
    }

    /** statement 확보 직후. 이미 취소 요청이 왔다면 여기서 바로 끊는다. */
    public void bind(long dbConnectionId, String runId, SqlExecutor.RunningQuery stmt) {
        if (runId == null || runId.isBlank() || stmt == null) return;
        String key = key(dbConnectionId, runId);
        running.put(key, stmt);
        if (pendingCancel.consume(key)) {
            doCancel(key, stmt);
        }
    }

    /**
     * 실행 종료 — 성공·실패 무관하게 모든 맵을 비운다. runId 가 매 실행마다 새 UUID 라 하나라도
     * 남기면 프로세스 수명 동안 단조 증가한다(취소 flag 도 예외 없음 — 호출자는 finally 보다 <b>먼저</b>
     * {@link #wasCancelled} 를 읽어 판정한다).
     */
    public void release(long dbConnectionId, String runId) {
        if (runId == null) return;
        String key = key(dbConnectionId, runId);
        running.remove(key);
        pendingCancel.consume(key);
        cancelled.remove(key);
        opened.remove(key);
    }

    /** 이 실행이 취소로 끝났는가 — 드라이버 예외 문구에 의존하지 않고 우리가 남긴 사실로 판단한다. */
    public boolean wasCancelled(long dbConnectionId, String runId) {
        return runId != null && cancelled.containsKey(key(dbConnectionId, runId));
    }

    /** 취소 시도 결과 — {@code reason} 은 화면 문구의 근거다. */
    public record CancelResult(boolean cancelled, String reason) {}

    /**
     * 취소 요청. 아직 statement 가 없으면 pending 으로 기억하고 bind 시점에 끊는다
     * ({@code pending} 은 "예약됨"이지 "끊었음"이 아니므로 {@code cancelled=false} 로 답한다).
     */
    public CancelResult cancel(long dbConnectionId, String runId) {
        if (runId == null || runId.isBlank()) {
            return new CancelResult(false, "runId 없음");
        }
        String key = key(dbConnectionId, runId);
        SqlExecutor.RunningQuery stmt = running.get(key);
        if (stmt != null) {
            return doCancel(key, stmt)
                    ? new CancelResult(true, "cancelled")
                    : new CancelResult(false, "드라이버가 취소를 거부했습니다");
        }
        // 실행 중 목록에 없다 — (a) 아직 statement 를 못 잡았거나, (b) 이미 끝났거나,
        // (c) 다른 인스턴스에서 돌고 있다. (a) 만 예약이 의미가 있어 pending 으로 남긴다.
        pendingCancel.reserve(key);
        // ⚠️ get 과 reserve 사이에 bind 가 put·consume 을 다 끝냈으면 그 예약을 소비할 bind 가 없다.
        // 예약 뒤에 한 번 더 본다. 예약을 지운 쪽(여기 또는 bind)만 끊어 두 번 끊지 않는다.
        stmt = running.get(key);
        if (stmt != null && pendingCancel.consume(key)) {
            return doCancel(key, stmt)
                    ? new CancelResult(true, "cancelled")
                    : new CancelResult(false, "드라이버가 취소를 거부했습니다");
        }
        return new CancelResult(false, "unknown-run");
    }

    private boolean doCancel(String key, SqlExecutor.RunningQuery stmt) {
        try {
            stmt.cancel();
            cancelled.put(key, Boolean.TRUE);
            log.info("[Query Guard trial] 실행 취소 run={}", key);
            return true;
        } catch (Exception e) {
            // 드라이버가 cancel 을 지원하지 않거나 이미 끝난 statement 다. 취소된 척하지 않는다.
            log.warn("[Query Guard trial] 취소 실패 run={}: {}", key, e.getMessage());
            return false;
        }
    }

    private static String key(long dbConnectionId, String runId) {
        return dbConnectionId + ":" + runId;
    }
}

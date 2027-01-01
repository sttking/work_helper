package com.daquv.quvi.service.queryguard;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.repository.QueryGuardStateChangeRepository;
import com.daquv.quvi.repository.QueryGuardVerdictRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.entity.QueryGuardAddedVia;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import com.daquv.quvi.entity.QueryGuardStateChange;
import com.daquv.quvi.entity.QueryGuardStateChangeReason;
import com.daquv.quvi.entity.QueryGuardVerdict;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 운영 화면용 조회 — 목록·상세와 <b>파생값 계산</b>을 맡는다.
 *
 * <p>파생값(최근 야간 실측 시각·소요, 라이브 소요, 차단 횟수)을 컬럼으로 들지 않는 것이 이 설계의
 * 요점이다(사실/파생 원칙). 대신 목록에서는 페이지 단위로 sqlId 별 최신 사건만 한 번에
 * 끌어온다 — 행마다 조회하면 N+1 이 되고, 전 이력을 받아 앱에서 접으면 이력 양에 비례한다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSqlQueryService {

    private final QueryGuardSqlRepository sqlRepository;
    private final QueryGuardVerdictRepository verdictRepository;
    private final QueryGuardExecutionRepository executionRepository;
    private final QueryGuardStateChangeRepository stateChangeRepository;
    private final TextStoreService textStoreService;
    private final QueryGuardSqlLifecycleService lifecycle;
    private final QueryGuardSettingsResolver settingsResolver;
    private final QueryGuardMeasurementOperator measurementOperator;
    private final QueryGuardSafePoolSyncTracker safePoolSyncTracker;

    /** 빈 {@code dbConnectionIds} 는 "전부"가 아니라 빈 페이지다. */
    @Transactional(readOnly = true)
    public Page<Map<String, Object>> listByState(Collection<Long> dbConnectionIds, QueryGuardSqlState state,
                                                 Pageable pageable) {
        if (dbConnectionIds.isEmpty()) return Page.empty(pageable);
        Page<QueryGuardSql> page = sqlRepository.findByDbConnectionIdInAndState(dbConnectionIds, state, pageable);
        List<Long> ids = page.getContent().stream().map(QueryGuardSql::getId).toList();
        Map<Long, Long> capByConn = new HashMap<>();
        if (ids.isEmpty()) return page.map(s -> baseRow(s, null, null, null, null, null, 0L, capByConn));

        Map<String, String> sqlById = textStoreService.readBatch(TextStoreEntityType.YAJA_SQL,
                ids.stream().map(String::valueOf).toList(), QueryGuardSqlLifecycleService.FIELD_SQL);
        Map<Long, QueryGuardExecution> latestNightly = latestSafeNightlyBySqlId(page.getContent(), capByConn);
        Map<Long, QueryGuardExecution> latestAny = latestBySqlId(ids);
        Map<Long, QueryGuardVerdict> latestVerdict = latestVerdictBySqlId(ids);
        Map<Long, QueryGuardStateChange> latestChange = latestChangeBySqlId(ids);
        Map<Long, Long> blockCounts = blockCountBySqlId(ids);

        return page.map(s -> baseRow(s, sqlById.get(String.valueOf(s.getId())),
                latestNightly.get(s.getId()), latestAny.get(s.getId()),
                latestVerdict.get(s.getId()), latestChange.get(s.getId()),
                blockCounts.getOrDefault(s.getId(), 0L), capByConn));
    }

    /** sqlId → 안전 라벨이 난 최신 NIGHTLY 관측 1건. 라벨은 그 행 DB Source 의 지금 임계로 낸다. */
    private Map<Long, QueryGuardExecution> latestSafeNightlyBySqlId(List<QueryGuardSql> rows,
                                                                    Map<Long, Long> capByConn) {
        Map<Long, List<Long>> idsByConn = new LinkedHashMap<>();
        for (QueryGuardSql s : rows) {
            idsByConn.computeIfAbsent(s.getDbConnectionId(), k -> new ArrayList<>()).add(s.getId());
        }
        Map<Long, QueryGuardExecution> latest = new LinkedHashMap<>();
        idsByConn.forEach((connId, ids) -> {
            long capMs = capByConn.computeIfAbsent(connId, lifecycle::executeCapMs);
            for (QueryGuardExecution e : executionRepository.findLatestSafeNightlyBySqlIdIn(ids, capMs)) {
                latest.putIfAbsent(e.getSqlId(), e);
            }
        });
        return latest;
    }

    /**
     * sqlId → <b>출처 무관</b> 최신 관측 1건. 목록의 "최근 실측" 열이 이것이다 —
     * {@code QueryGuardSqlLifecycleService.loadSafeEntries} 가 판정측에 실을 때 고르는 것과 같은 규칙이라,
     * 화면에 보이는 수가 곧 모델에 들어간 수다. ⛔ 출처를 NIGHTLY 로 좁히지 말 것: 운영자가 화면에서 건
     * 1회 실측(TRIAL)이 안 보이면 "쟀는데 아무 데도 안 나타난다"가 되고, 특히 그 실측이 BLOCKED 행을
     * 느린 증거로 만드는 유일한 손잡이라 판정에 쓰이는지를 화면에서 확인할 길이 없어진다.
     */
    private Map<Long, QueryGuardExecution> latestBySqlId(List<Long> ids) {
        Map<Long, QueryGuardExecution> latest = new LinkedHashMap<>();
        for (QueryGuardExecution e : executionRepository.findLatestBySqlIdIn(ids)) {
            latest.putIfAbsent(e.getSqlId(), e);
        }
        return latest;
    }

    /** sqlId → 최신 판정 1건. 차단 목록의 "점수 &lt; 임계" 근거 열이 여기서 나온다. */
    private Map<Long, QueryGuardVerdict> latestVerdictBySqlId(List<Long> ids) {
        Map<Long, QueryGuardVerdict> latest = new LinkedHashMap<>();
        for (QueryGuardVerdict v : verdictRepository.findLatestBySqlIdIn(ids)) {
            latest.putIfAbsent(v.getSqlId(), v);
        }
        return latest;
    }

    /** sqlId → 최신 전이 1건. 차단 사유(유사도/실측 timeout/사람)를 여기서 파생한다. */
    private Map<Long, QueryGuardStateChange> latestChangeBySqlId(List<Long> ids) {
        Map<Long, QueryGuardStateChange> latest = new LinkedHashMap<>();
        for (QueryGuardStateChange c : stateChangeRepository.findBySqlIdInOrderByChangedAtDesc(ids)) {
            latest.putIfAbsent(c.getSqlId(), c);
        }
        return latest;
    }

    /** sqlId → 차단 횟수. BLOCK 판정 count 에서 파생 — 컬럼으로 들지 않는다. */
    private Map<Long, Long> blockCountBySqlId(List<Long> ids) {
        Map<Long, Long> counts = new LinkedHashMap<>();
        for (Object[] row : verdictRepository.countByVerdictGrouped(
                ids, QueryGuardSqlLifecycleService.VERDICT_BLOCK)) {
            counts.put((Long) row[0], ((Number) row[1]).longValue());
        }
        return counts;
    }

    private Map<String, Object> baseRow(QueryGuardSql s, String sqlText,
                                        QueryGuardExecution nightly, QueryGuardExecution latest,
                                        QueryGuardVerdict verdict, QueryGuardStateChange change, long blockCount,
                                        Map<Long, Long> capByConn) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("dbConnectionId", s.getDbConnectionId());
        m.put("sqlHash", s.getSqlHash());
        m.put("state", s.getState());
        m.put("addedVia", s.getAddedVia());
        m.put("stateChangedAt", s.getStateChangedAt());
        m.put("createdAt", s.getCreatedAt());
        m.put("sqlText", sqlText);
        // 파생 — 컬럼이 아니라 사건에서 접은 값.
        // 검증 시각·시효는 여전히 NIGHTLY 만이다 — 운영자가 건 1회 실측(TRIAL)은 검증이 아니라 관측이라
        // 안전 시효를 갱신하지 않는다(그것까지 갱신하면 재검증 없이 시효가 리셋된다). timeout 으로 끝난 NIGHTLY 도
        // 검증이 아니다.
        m.put("lastVerifiedAt", nightly != null ? nightly.getObservedAt() : null);
        m.put("verifiedStale", verifiedStale(nightly));
        // 최근 실측 — 출처 무관. timedOut 은 판정측 적재와 <b>같은 규칙</b>(지금 임계로 파생)으로 낸다:
        // 이 플래그가 곧 "이 행이 느린 증거로 판정측에 실리나"이므로, 화면이 다른 규칙으로 계산하면
        // 목록은 timeout 이라는데 모델은 못 받는 상태가 생긴다.
        m.put("lastExecutionTimeMs", latest != null ? latest.getExecutionTimeMs() : null);
        m.put("lastExecutionTimedOut", latest != null && QueryGuardSqlLifecycleService.isTimeout(latest,
                capByConn.computeIfAbsent(s.getDbConnectionId(), lifecycle::executeCapMs)));
        m.put("lastExecutionSource", latest != null ? latest.getSource() : null);
        m.put("lastExecutionAt", latest != null ? latest.getObservedAt() : null);
        // 실측 없이 느린 증거가 된 행 — 운영자가 직접 내린 BLOCKED. 이 값이 없으면 목록이 그 행을
        // "—"(아무 데도 안 쓰임)로 보여 주는데, 실제로는 판정측에 느린 증거로 실려 있다
        // (판정 규칙의 정본은 QueryGuardSqlLifecycleService.loadSafeEntries — 같은 술어를 여기서도 쓴다).
        m.put("slowEvidenceDeclared", s.getState() == QueryGuardSqlState.BLOCKED
                && change != null && change.getReason() == QueryGuardStateChangeReason.HUMAN_DECLARE_SLOW);
        m.put("topScore", verdict != null ? verdict.getTopScore() : null);
        m.put("appliedThreshold", verdict != null ? verdict.getAppliedThreshold() : null);
        m.put("lastVerdictAt", verdict != null ? verdict.getJudgedAt() : null);
        m.put("stateReason", change != null ? change.getReason() : null);
        m.put("blockCount", blockCount);
        return m;
    }

    /**
     * 검증 유효기간 만료 여부. <b>화면이 아니라 서버가 정한다</b> — 시각을 타임존 없는
     * {@code LocalDateTime}(서버 wall-clock)으로 내보내므로, 브라우저가 {@code Date.now()} 에서 그 값을
     * 빼면 운영자 PC 타임존만큼 어긋난 일수가 나온다. 게다가 같은 화면의 "N건 시효 초과" 배너는
     * {@link QueryGuardSqlRepository#countStaleSafe} 가 세므로, 화면이 따로 계산하면 배너와 행 배지가 경계에서
     * 서로 다른 말을 한다. 그래서 <b>그 쿼리와 같은 규칙</b>(안전 라벨이 난 최신 NIGHTLY 관측이 컷오프보다
     * 오래됐거나 아예 없음)으로 여기서 파생한다.
     */
    private boolean verifiedStale(QueryGuardExecution nightly) {
        if (nightly == null || nightly.getObservedAt() == null) return true;
        return nightly.getObservedAt().isBefore(
                LocalDateTime.now().minusDays(settingsResolver.safetyTtlDays()));
    }

    /**
     * 한 SQL 의 전체 이력. 운영자가 이 화면에서 하려는 판단은 "이게 정말 이 상태여야 하나"이고,
     * 그러려면 <b>무슨 일이 있었는지</b>가 필요하다 — 판정·실행·전이·튜닝 시도를 함께 낸다.
     */
    @Transactional(readOnly = true)
    public Map<String, Object> detail(Long sqlId) {
        QueryGuardSql s = sqlRepository.findById(sqlId).orElse(null);
        if (s == null) return Map.of();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", s.getId());
        m.put("dbConnectionId", s.getDbConnectionId());
        m.put("sqlHash", s.getSqlHash());
        m.put("state", s.getState());
        m.put("addedVia", s.getAddedVia());
        m.put("stateChangedAt", s.getStateChangedAt());
        m.put("createdAt", s.getCreatedAt());
        m.put("sqlText", lifecycle.readSql(sqlId));
        m.put("blockCount", verdictRepository.countBySqlIdAndVerdict(
                sqlId, QueryGuardSqlLifecycleService.VERDICT_BLOCK));
        // 목록 행과 같은 파생값 — 없으면 상세의 "Last Verified" 가 검증된 SQL 에도 "한 번도 검증 안 됨"으로
        // 보인다(목록은 맞고 상세만 틀린 모양이라 운영자가 어느 쪽을 믿을지 알 수 없다).
        QueryGuardExecution lastNightly = latestSafeNightlyBySqlId(List.of(s), new HashMap<>()).get(sqlId);
        m.put("lastVerifiedAt", lastNightly != null ? lastNightly.getObservedAt() : null);
        m.put("verifiedStale", verifiedStale(lastNightly));

        Pageable recent = PageRequest.of(0, 20);

        // 판정 이력 — 차단 근거(점수·임계·모델)가 여기 있다.
        List<Map<String, Object>> verdicts = new ArrayList<>();
        for (QueryGuardVerdict v : verdictRepository.findBySqlIdOrderByJudgedAtDesc(sqlId, recent)) {
            Map<String, Object> vm = new LinkedHashMap<>();
            vm.put("judgedAt", v.getJudgedAt());
            vm.put("verdict", v.getVerdict());
            vm.put("topScore", v.getTopScore());
            vm.put("appliedThreshold", v.getAppliedThreshold());
            vm.put("modelVersion", v.getModelVersion());
            vm.put("userId", v.getUserId());
            vm.put("workflowId", v.getWorkflowId());
            // 판정이 견준 이웃(최근접 느린·빠른 SQL 의 id)은 이 사유 문장에만 남는다 — 상세가 그 SQL 로 잇는다.
            // 판정 로그(/query-guard/gate/logs)와 같은 이름·같은 원문(JSON 배열 문자열)이다.
            vm.put("rationaleJson", v.getRationaleJson());
            verdicts.add(vm);
        }
        m.put("verdicts", verdicts);

        // 실행 이력 — 라벨은 저장값이 아니라 지금 임계로 파생한다(판정측 적재와 같은 규칙).
        List<Map<String, Object>> executions = new ArrayList<>();
        long capMs = lifecycle.executeCapMs(s.getDbConnectionId());
        for (QueryGuardExecution e : executionRepository.findBySqlIdOrderByObservedAtDesc(sqlId, recent)) {
            Map<String, Object> em = new LinkedHashMap<>();
            em.put("observedAt", e.getObservedAt());
            em.put("source", e.getSource());
            em.put("executionTimeMs", e.getExecutionTimeMs());
            em.put("timedOut", e.getTimedOut());
            em.put("label", QueryGuardSqlLifecycleService.isTimeout(e, capMs) ? "timeout" : "normal");
            executions.add(em);
        }
        m.put("executions", executions);

        // 전이 이력 — "왜 안전 풀에서 빠졌나"가 여기 남는다.
        List<Map<String, Object>> changes = new ArrayList<>();
        for (QueryGuardStateChange c : stateChangeRepository.findBySqlIdOrderByChangedAtDesc(sqlId, recent)) {
            Map<String, Object> cm = new LinkedHashMap<>();
            cm.put("changedAt", c.getChangedAt());
            cm.put("fromState", c.getFromState());
            cm.put("toState", c.getToState());
            cm.put("reason", c.getReason());
            cm.put("note", c.getNote());
            changes.add(cm);
        }
        m.put("stateChanges", changes);

        return m;
    }

    /** 판정 로그 화면 — 사건 대응 진입점(누가·어느 Workflow). 빈 {@code dbConnectionIds} 는 "전부"가 아니라 빈 페이지다. */
    @Transactional(readOnly = true)
    public Page<QueryGuardVerdict> listVerdicts(Collection<Long> dbConnectionIds, String verdict, Pageable pageable) {
        if (dbConnectionIds.isEmpty()) return Page.empty(pageable);
        return verdict != null && !verdict.isBlank()
                ? verdictRepository.findInConnectionsByVerdict(dbConnectionIds, verdict, pageable)
                : verdictRepository.findInConnections(dbConnectionIds, pageable);
    }

    /**
     * 개요 탭 한 판정 — 상태별 집계 + 게이트 차단 기준 + 최소 건수 충족 여부. 화면이 여러 엔드포인트를
     * 조립하지 않도록 서버가 한 번에 낸다(개요는 판정 화면이지 목록이 아니다).
     */
    @Transactional(readOnly = true)
    public Map<String, Object> summary(long dbConnectionId, int minSafePoolSize, double threshold,
                                       int safetyTtlDays) {
        return summary(dbConnectionId, minSafePoolSize, threshold, safetyTtlDays, LocalDateTime.now());
    }

    // 세 컷오프(유효기간·12시간·1시간)는 한 시각에서 잰다 — 따로 now() 를 부르면 한 개요 안에서 기준이 어긋나고,
    // 경계 행(정확히 12시간 전 등)을 test 가 고정 시각으로 잠글 수 없다.
    Map<String, Object> summary(long dbConnectionId, int minSafePoolSize, double threshold,
                                int safetyTtlDays, LocalDateTime now) {
        long safe = sqlRepository.countByDbConnectionIdAndState(dbConnectionId, QueryGuardSqlState.SAFE);
        long injected = sqlRepository.countByDbConnectionIdAndStateAndAddedVia(
                dbConnectionId, QueryGuardSqlState.SAFE, QueryGuardAddedVia.HUMAN_INJECTION);
        long capMs = lifecycle.executeCapMs(dbConnectionId);
        long stale = sqlRepository.countStaleSafe(dbConnectionId, now.minusDays(safetyTtlDays), capMs);
        // min — 두 집계 사이에 행이 등록돼도 유효기간 초과 수가 음수가 되지 않는다.
        long neverVerified = Math.min(stale, sqlRepository.countNeverVerifiedSafe(dbConnectionId, capMs));
        long candidate = sqlRepository.countByDbConnectionIdAndState(dbConnectionId, QueryGuardSqlState.CANDIDATE);
        long candidateRecent = sqlRepository.countByDbConnectionIdAndStateAndStateChangedAtAfter(
                dbConnectionId, QueryGuardSqlState.CANDIDATE, now.minusHours(12));
        long blocked = sqlRepository.countByDbConnectionIdAndState(dbConnectionId, QueryGuardSqlState.BLOCKED);
        // PENDING 은 어느 pool 도 아니라 탭에 안 뜨지만 집계에는 낸다 — 안 그러면 게이트가 판정한
        // SQL 인데 화면 어디에도 없는 행이 생긴다. 이 수가 계속 늘면 "판정은 되는데 실행 관측이
        // 안 이어지고 있다"는 신호다(게이트↔실행 배선 고장).
        long pending = sqlRepository.countByDbConnectionIdAndState(dbConnectionId, QueryGuardSqlState.PENDING);
        // 1시간 넘게 대기에 남아 있는 것 — 이게 진짜 신호다. 총 대기 수는 정상 트래픽에서도
        // 순간적으로 오르내리므로(판정~실행 사이의 몇 초) 그것만으로는 고장을 가릴 수 없다.
        long pendingStale = sqlRepository.countByDbConnectionIdAndStateAndStateChangedAtBefore(
                dbConnectionId, QueryGuardSqlState.PENDING, now.minusHours(1));

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dbConnectionId", dbConnectionId);
        m.put("safeCount", safe);
        m.put("safeInjectedCount", injected);
        // 재검증이 필요한 전체. 검증된 적 없는 것과 유효기간이 지난 것의 합이라 이 수만으로 "기간이 지났다" 고 말하지 않는다.
        m.put("safeStaleCount", stale);
        m.put("safeNeverVerifiedCount", neverVerified);
        m.put("safeExpiredCount", stale - neverVerified);
        m.put("candidateCount", candidate);
        m.put("candidateRecent12hCount", candidateRecent);
        m.put("pendingCount", pending);
        m.put("pendingStale1hCount", pendingStale);
        m.put("blockedCount", blocked);
        m.put("blockedPendingCount", blocked); // 상태가 곧 미해소 — 해소하면 상태가 바뀐다
        m.put("minSafePoolSize", minSafePoolSize);
        m.put("similarityBlockThreshold", threshold);
        m.put("safetyTtlDays", safetyTtlDays);
        m.put("mature", safe >= minSafePoolSize);
        // 실측이 도는가 — pool 이 차 있어도 담당자가 없으면 밤마다 아무것도 재지 않는다. 그 사실이
        // 여기 안 뜨면 "재검증이 멈춘 pool" 과 "재검증 중인 pool" 이 화면에서 같은 모양이다.
        String operator = measurementOperator.operatorOf(dbConnectionId);
        m.put("measurementOperatorUserId", operator);
        m.put("measurementHaltReason", measurementOperator.rejectionFor(dbConnectionId));
        // 판정측 pool 이 이 DbSource 의 SAFE 집합과 어긋난 채인가. 이게 안 뜨면 "등록은 됐는데 판정에
        // 안 쓰인다"가 다음 야간 resync_pool 까지 화면 어디에도 나타나지 않는다.
        QueryGuardSafePoolSyncTracker.Failure resyncFailure = safePoolSyncTracker.failureFor(dbConnectionId);
        m.put("poolResyncFailed", resyncFailure != null);
        m.put("poolResyncFailedSince", resyncFailure != null ? resyncFailure.since() : null);
        m.put("poolResyncError", resyncFailure != null ? resyncFailure.message() : null);
        return m;
    }
}

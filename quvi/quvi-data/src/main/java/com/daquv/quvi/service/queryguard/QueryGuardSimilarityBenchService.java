package com.daquv.quvi.service.queryguard;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.repository.QueryGuardExecutionRepository;
import com.daquv.quvi.repository.QueryGuardSqlRepository;
import com.daquv.quvi.service.queryguard.gate.similarity.SafePoolEntry;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityService;
import com.daquv.quvi.service.queryguard.gate.similarity.SimilarityResult;
import com.daquv.quvi.entity.QueryGuardExecution;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/**
 * Query Guard 유사도 <b>Bench</b> 하니스 — 판정 모델을 테스트 집합으로 재보는 진단 도구.
 *
 * <p>재는 모델은 <b>라이브 게이트가 지금 쓰는 그 모델</b>이다({@link SimilarityService}).
 * 모델은 같되 <b>Bench bank 로 격리</b>되어 Bench 적재가 판정용 bank 를 덮지 않는다. 이 격리가
 * "read-only 진단"의 실체이며, 여기서 고르거나 추가한 SQL 은 <b>라이브 안전 풀에 절대 들어가지
 * 않는다</b>(풀에 넣을 건 풀 탭에서).</p>
 *
 * <p>화면 흐름을 그대로 받친다:</p>
 * <ol>
 *   <li>{@link #poolCandidates} — 풀(safe/candidate/blocked)을 실측시간과 함께 나열 → 테스트 대상 고르기 picker.</li>
 *   <li>{@link #loadTestSet} — 사용자가 <b>고르고/추가한</b> 테스트 집합을 적재(full replace, 항목별 실측
 *       실행시간 동반). 실행시간 없는 추가분 측정은 기존 {@code /query-guard/similarity/trial-run}(read-only 캡 실측) 재사용.</li>
 *   <li>{@link #probe} — 한 SQL 을 검색 → 최근접 이웃. 각 이웃의 실행시간은 <b>브라우저가 쥔 테스트 집합에서
 *       sqlId 로 조인</b>해 유사도순 ↔ 실행시간순을 나란히 비교한다(quvi-data 는 순위 통계를 만들지 않는다).</li>
 * </ol>
 *
 * <p><b>단일 테스트 집합</b>: 기준(검색 대상)과 비교(실행시간) 집합을 나누지 않는다 — 사용자가 조립한 한
 * 묶음이 엔드포인트에 적재되는 풀이자 실행시간 조인의 원천이다. sqlId 공간은 브라우저가 소유한다(풀 항목=실제
 * {@code quvi_yaja_sql.id}, 추가 항목=브라우저가 매긴 음수 임시 id). quvi-data 는 id 의 의미를 모르고 그대로
 * 실어보내고 그대로 돌려받는다.</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSimilarityBenchService {

    private static final int PREVIEW_LEN = 160;

    private final DbSourceService dbConnectionService;
    private final QueryGuardSqlLifecycleService lifecycle;
    private final QueryGuardSqlRepository sqlRepository;
    private final QueryGuardExecutionRepository executionRepository;
    private final TextStoreService textStoreService;
    private final QueryGuardBenchLoadRegistry loadRegistry;
    private final SimilarityService similarity;

    // ── 1. 테스트 대상 picker ───────────────────────────────────────────────────

    /**
     * 풀(safe/candidate/blocked)을 실측시간과 함께 나열한다 — "테스트 대상 고르기" picker 의 원천.
     * 실행시간은 출처 무관 최신 관측 1건, 없으면 실측 없이 느린 증거인 행(운영자 강등)의 파생값,
     * 그것도 없으면 null(→ 추가 시 trial-run 으로 측정 필요).
     *
     * @return 각 행 {@code {sqlId, state, preview, executionTimeMs, timedOut, hasExecution}}.
     */
    public List<Map<String, Object>> poolCandidates(long dbConnectionId) {
        requireConn(dbConnectionId);
        List<QueryGuardSql> all = new ArrayList<>();
        for (QueryGuardSqlState st : List.of(QueryGuardSqlState.SAFE, QueryGuardSqlState.CANDIDATE, QueryGuardSqlState.BLOCKED)) {
            all.addAll(sqlRepository.findByDbConnectionIdAndState(dbConnectionId, st));
        }
        List<Long> ids = all.stream().map(QueryGuardSql::getId).toList();

        Map<Long, QueryGuardExecution> latest = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            for (QueryGuardExecution e : executionRepository.findBySqlIdInOrderByObservedAtDesc(ids)) {
                latest.putIfAbsent(e.getSqlId(), e);
            }
        }
        List<String> idStrs = ids.stream().map(String::valueOf).toList();
        Map<String, String> texts = idStrs.isEmpty()
                ? Map.of()
                : textStoreService.readBatch(TextStoreEntityType.YAJA_SQL, idStrs, QueryGuardSqlLifecycleService.FIELD_SQL);
        // 실측 없이 느린 증거인 행(운영자 강등)도 "측정된 것"으로 낸다 — 여기서 미측정으로 보이면 ② 의
        // "미측정 실측"이 그 행을 다시 고객 DB 에 던진다. 운영자가 재실행을 피하려고 내린 것인데.
        Map<Long, Long> declaredSlow = lifecycle.declaredSlowMeasurement(dbConnectionId, ids);
        long capMs = lifecycle.executeCapMs(dbConnectionId);

        List<Map<String, Object>> out = new ArrayList<>(all.size());
        for (QueryGuardSql s : all) {
            String sql = texts.get(String.valueOf(s.getId()));
            QueryGuardExecution ex = latest.get(s.getId());
            boolean timedOut = QueryGuardSqlLifecycleService.isTimeout(ex, capMs);
            Long declaredMs = timedOut ? null : declaredSlow.get(s.getId());
            boolean hasExec = (ex != null && ex.getExecutionTimeMs() != null) || declaredMs != null;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sqlId", s.getId());
            row.put("state", s.getState().name());
            row.put("preview", preview(sql));
            row.put("executionTimeMs", declaredMs != null ? declaredMs
                    : (ex != null ? ex.getExecutionTimeMs() : null));
            row.put("timedOut", timedOut || declaredMs != null);
            row.put("hasExecution", hasExec);
            out.add(row);
        }
        return out;
    }

    // ── 2. 테스트 집합 적재 ─────────────────────────────────────────────────────

    /**
     * 사용자가 조립한 테스트 집합을 대상 엔드포인트에 적재한다(full replace). 각 항목에는 서버가 읽은
     * 실측 실행시간이 {@code last_measured} 로 함께 나간다.
     *
     * @param items 각 {@code {id, sql?}}. {@code sql} 이 있으면 그대로(브라우저 추가 항목, id&le;0 임시),
     *              없으면 {@code id}(&gt;0, 풀 항목)로 text_store 에서 물리 SQL 을 읽는다.
     * @param runId  화면이 만든 토큰. 주면 항목마다 진행 상황을 {@link QueryGuardBenchLoadRegistry} 에 적고
     *               항목 경계에서 중단 요청을 확인한다. null 이면 종전처럼 끝까지 돈다.
     * @return {@code {endpoint, dbConnectionId, sent, indexed, withMeasurement}},
     *         중단이면 {@code {cancelled:true, prepared}}.
     *         indexed 는 실제로 색인된 수 — 읽히지 않아 bank 에서 탈락한 항목을 여기서만 알 수 있다.
     */
    public Map<String, Object> loadTestSet(String userId, long dbConnectionId,
                                           List<Map<String, Object>> items, String runId) {
        String target = similarity.target();
        DbSource conn = requireConn(dbConnectionId);
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("테스트 집합이 비었습니다");
        }
        // Universe 게이트(컨트롤러)는 dbConnectionId 만 잰다 — 다른 DB Source 의 풀 id 를 받으면 그 본문이 bank 에 실려
        // probe 의 이웃으로 돌아 나간다.
        List<Long> otherIds = lifecycle.idsOfOtherConnections(dbConnectionId, poolIds(items));
        if (!otherIds.isEmpty()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "다른 DB Source 의 풀 항목입니다: " + otherIds);
        }
        boolean cancelled = false;
        int withMeasurement = 0;
        // 실측 없이 느린 증거인 행(운영자 강등) — 라이브 적재와 같은 파생값을 싣기 위해 규칙 소유자에게 묻는다.
        // 이게 없으면 그 행이 Bench 에서만 "측정 없음 = FAST" 로 실려, 하니스가 라이브와 반대로 판정한다.
        Map<Long, Long> declaredSlow = lifecycle.declaredSlowMeasurement(dbConnectionId, poolIds(items));
        long capMs = lifecycle.executeCapMs(dbConnectionId);
        List<SafePoolEntry> pool = new ArrayList<>(items.size());
        loadRegistry.open(dbConnectionId, runId, items.size());
        try {
            for (Map<String, Object> it : items) {
                // 항목 경계에서만 끊는다 — 한 바퀴가 text_store 결합 읽기 1회다.
                if (loadRegistry.isCancelled(dbConnectionId, runId)) {
                    cancelled = true;
                    break;
                }
                if (!(it.get("id") instanceof Number n)) {
                    throw new IllegalArgumentException("각 항목은 id(number) 필수");
                }
                long id = n.longValue();
                String sql = it.get("sql") instanceof String s && !s.isBlank() ? s : null;
                if (sql == null) {
                    if (id <= 0) {
                        throw new IllegalArgumentException("추가 항목(id<=0)은 sql 필수");
                    }
                    sql = lifecycle.readSql(id); // 풀 항목 — text_store 에서 결합해 읽음
                }
                if (sql == null || sql.isBlank()) {
                    loadRegistry.step(dbConnectionId, runId, "");
                    continue;
                }
                SafePoolEntry entry = poolEntry(id, sql, it, declaredSlow.get(id), capMs);
                if (entry.hasMeasurement()) {
                    withMeasurement++;
                }
                pool.add(entry);
                loadRegistry.step(dbConnectionId, runId, preview(sql));
            }

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("endpoint", target);
            out.put("dbConnectionId", dbConnectionId);
            // 중단이면 replace_pool 을 보내지 않는다 — full replace 라 중간까지 모은 것을 밀어 넣으면
            // bank 가 반쪽으로 덮인다. 안 보내면 엔드포인트는 직전 상태 그대로다.
            if (cancelled) {
                out.put("cancelled", true);
                out.put("prepared", pool.size());
                out.put("sent", 0);
                out.put("withMeasurement", withMeasurement);
                return out;
            }

            loadRegistry.phase(dbConnectionId, runId, QueryGuardBenchLoadRegistry.PHASE_PUSH);
            // Bench bank 로만 적재된다 — 라이브 판정용 bank 는 통로가 건드리지 않는다.
            int indexed = similarity.replaceBenchPool(dbConnectionId, conn.resolveDialect(), pool);

            out.put("cancelled", false);
            out.put("sent", pool.size());
            out.put("indexed", indexed);
            out.put("withMeasurement", withMeasurement);
            return out;
        } finally {
            loadRegistry.release(dbConnectionId, runId);
        }
    }

    /** 적재 항목 중 풀 행(id&gt;0)의 id — 파생 실측을 한 번에 물어보기 위한 목록. */
    private static List<Long> poolIds(List<Map<String, Object>> items) {
        List<Long> ids = new ArrayList<>();
        for (Map<String, Object> it : items) {
            if (it.get("id") instanceof Number n && n.longValue() > 0) ids.add(n.longValue());
        }
        return ids;
    }

    /** 진행 상황 — 폴링용. 이 인스턴스가 모르는 runId 는 {@code found=false}(실패가 아니다). */
    public QueryGuardBenchLoadRegistry.Snapshot loadProgress(long dbConnectionId, String runId) {
        return loadRegistry.snapshot(dbConnectionId, runId);
    }

    /**
     * 중단 요청.
     *
     * @return 이 인스턴스가 그 적재를 알고 있었는지. false 는 "예약됨"이지 "멈췄음"이 아니다.
     */
    public boolean cancelLoad(long dbConnectionId, String runId) {
        return loadRegistry.cancel(dbConnectionId, runId);
    }

    // ── 2-1. 적재 상태 조회 ─────────────────────────────────────────────────────

    /**
     * 지금 Bench bank 에 <b>실제로</b> 무엇이 올라가 있는지 되묻는다.
     *
     * <p>적재 상태를 이 서비스가 기억해 두지 않는 이유: bank 는 판정하는 쪽의 <b>프로세스 메모리</b>에
     * 있어 재기동이 조용히 비운다. 여기는 마지막에 무엇을 밀어넣었는지만 알고, 그것은 그 순간 이후로
     * 거짓이 될 수 있다.</p>
     *
     * @return {@code {endpoint, received, entries, indexed, modelVersion}}
     */
    public Map<String, Object> bankStatus(String userId, long dbConnectionId) {
        requireConn(dbConnectionId);
        SimilarityService.BankStatus status = similarity.benchStatus(dbConnectionId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("endpoint", similarity.target());
        // received 는 entries>0 이 아니다 — "0건이라고 들었다"와 "아무것도 못 들었다"를 가른다.
        out.put("received", status.received());
        out.put("entries", status.entries());
        out.put("indexed", status.indexed());
        out.put("modelVersion", status.modelVersion());
        return out;
    }

    // ── 3. 프로브 ───────────────────────────────────────────────────────────────

    /**
     * 한 SQL 을 대상 엔드포인트로 검색한다. 먼저 {@link #loadTestSet}
     * 으로 테스트 집합이 적재돼 있어야 이웃이 나온다.
     *
     * <p>이웃별 실행시간 조인·유사도순↔실행시간순 비교는 브라우저 몫이다 — 여기선 이웃(sqlId, safeSql,
     * score)과 판정측이 실어 온 것을 그대로 옮긴다.</p>
     *
     * <p><b>권고 판정을 빼지 말 것</b>: BLOCK/PASS 를 정하는 것은 점수가 아니라 {@code verdict} 다
     * (점수는 빠른 쪽 최근접 유사도일 뿐이다). 이것을 안 실으면 화면이 점수에 임계를 걸어 판정하게
     * 되는데, 그건 라이브 판정이 아니다 — 하니스가 재는 모델과 화면이 보여 주는 판정이 갈린다.</p>
     *
     * @return {@code {endpoint, dbConnectionId, modelVersion, neighborCount, neighbors[],
     *         advisoryVerdict, verdict3, evidence}} — 뒤 셋은 이력이 없어 판정을 못 낸 경우 null.
     */
    public Map<String, Object> probe(String userId, long dbConnectionId, String sql, Integer k) {
        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("sql 필수");
        }
        requireConn(dbConnectionId);
        SimilarityResult result = similarity.probe(dbConnectionId, sql, SimilarityView.clampK(k));
        List<Map<String, Object>> neighbors = SimilarityView.neighbors(result.neighbors());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("endpoint", similarity.target());
        out.put("dbConnectionId", dbConnectionId);
        out.put("modelVersion", result.modelVersion());
        out.put("neighborCount", neighbors.size());
        out.put("neighbors", neighbors);
        // 권고 판정이 없는 모델에서는 셋 다 null 이고, 화면은 그것을 "임계 경로"로 읽는다.
        out.put("advisoryVerdict", result.verdict());
        out.put("verdict3", result.verdict3());
        out.put("evidence", evidence(result.evidence()));
        return out;
    }

    /**
     * 근거를 화면이 읽는 키 이름으로 옮긴다.
     *
     * <p>키는 <b>판정측이 쓰던 이름 그대로</b>다. 화면이 근거를 그리는 데만 쓰고 quvi-data 는 해석하지
     * 않으므로, 이름을 바꾸면 판정측이 필드를 늘릴 때마다 화면과 여기가 같이 따라가야 한다.
     */
    private static Map<String, Object> evidence(SimilarityResult.Evidence evidence) {
        if (evidence == null) {
            return null;
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("best_fast_id", evidence.bestFastId());
        out.put("best_fast_sim", evidence.bestFastSim());
        out.put("best_slow_id", evidence.bestSlowId());
        out.put("best_slow_sim", evidence.bestSlowSim());
        out.put("v1", evidence.v1());
        out.put("rule", evidence.rule());
        out.put("signature", evidence.signature());
        out.put("vetoed", evidence.vetoed());
        out.put("discounted", evidence.discounted());
        return out;
    }

    /**
     * 적재 항목의 실측 실행시간 — wire 의 named 필드 {@code last_measured} 로 나간다.
     *
     * <p>⛔ 이 값을 빼고 적재하지 말 것 — <b>모델이 각 안전 SQL 의 속도를 모르는 채 bank 를 세운다</b>.
     * "빠른 것과 닮았는가"를 판정하는 모델에게 속도를 안 주는 셈이다.</p>
     *
     * <p>풀 항목(id&gt;0)은 <b>서버가 최신 관측을 직접 읽는다</b>(브라우저 값을 신뢰하지 않는다).
     * 추가 항목(id&le;0)은 풀 밖이라 관측 기록이 없으므로 브라우저가 trial-run 으로 잰 값을 받는다.</p>
     *
     * @param declaredSlowCapMs 실측은 없지만 운영자가 "느리다"고 선언한 행이면 그때 실을 소요(ms).
     *                          라이브 적재와 같은 규칙이어야 하므로 값은 호출자가 규칙 소유자에게서 받아 넘긴다.
     *
     * @return 그 항목의 pool 원소. 측정이 없으면 {@code last_measured} 없이 실린다.
     */
    private SafePoolEntry poolEntry(long id, String sql, Map<String, Object> item, Long declaredSlowCapMs,
                                    long capMs) {
        Long ms = null;
        boolean timedOut = false;
        if (id > 0) {
            QueryGuardExecution latest = executionRepository.findBySqlIdInOrderByObservedAtDesc(List.of(id))
                    .stream().findFirst().orElse(null);
            if (latest != null) {
                ms = latest.getExecutionTimeMs();
                timedOut = QueryGuardSqlLifecycleService.isTimeout(latest, capMs);
            }
            // 실측이 timeout 이 아니면 선언이 자리를 채운다 — 실측이 이기는 순서는 라이브와 같다.
            if (!timedOut && declaredSlowCapMs != null) {
                ms = declaredSlowCapMs;
                timedOut = true;
            }
        } else {
            if (item.get("execMs") instanceof Number n) {
                ms = n.longValue();
            }
            timedOut = Boolean.TRUE.equals(item.get("timedOut"));
        }
        // 측정이 없으면 실측 자리를 비운다 — 0ms 로 읽히면 "가장 빠른 것"이 된다.
        return ms == null && !timedOut ? new SafePoolEntry(id, sql) : new SafePoolEntry(id, sql, ms, timedOut);
    }

    // ── shared ────────────────────────────────────────────────────────────────

    private static String preview(String sql) {
        if (sql == null) {
            return "";
        }
        String flat = sql.replaceAll("\\s+", " ").trim();
        return flat.length() <= PREVIEW_LEN ? flat : flat.substring(0, PREVIEW_LEN) + "…";
    }

    private DbSource requireConn(long dbConnectionId) {
        return dbConnectionService.findById(dbConnectionId)
                .orElseThrow(() -> SimilarityView.dbSourceNotFound(dbConnectionId));
    }

}

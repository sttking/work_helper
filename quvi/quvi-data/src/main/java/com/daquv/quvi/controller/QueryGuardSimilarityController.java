package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.service.queryguard.QueryGuardBenchLoadRegistry;
import com.daquv.quvi.service.queryguard.QueryGuardSimilarityBenchService;
import com.daquv.quvi.service.queryguard.QueryGuardSimilarityProbeService;
import com.daquv.quvi.service.queryguard.QueryGuardTrialRunRegistry;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 운영 UI "풀" 탭의 <b>유사도 검색 프로브</b> API — 조회와 변경 사이의 경첩.
 * 운영자·연구소가 임의 SQL 을 게이트와 같은 규칙으로 판정해 보고, 등록 전 캡 걸린 1회 실측을 한다.
 *
 * <p>NL2SQL 실행 경로와 무관한 read-only 도구다 — 감사 로그·blocked pool 적재 같은 부작용이 없다.
 * 근거는 {@link QueryGuardSimilarityProbeService} javadoc.</p>
 *
 * <p>HTTP 메서드 GET/POST only(CLAUDE.md 전 seam 규약). 검색이 POST 인 것은 SQL 본문이 URL 길이
 * 제한·프록시 로그에 걸리지 않게 하려는 것(조회 의미지만 body 필요).</p>
 */
@Slf4j
@RestController
@RequestMapping("/query-guard/similarity")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardSimilarityController {

    private final QueryGuardSimilarityProbeService probeService;
    private final QueryGuardSimilarityBenchService benchService;
    private final UniverseScopeGuard scopeGuard;

    /**
     * body: {@code {dbConnectionId, sql, k?, threshold?}}.
     * {@code threshold} 는 이 호출에만 적용되는 실험용 override — <b>저장되지 않는다</b>.
     */
    @PostMapping("/search")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> search(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        String sql = body.get("sql") instanceof String s ? s : null;
        Integer k = body.get("k") instanceof Number n ? n.intValue() : null;
        Double threshold = body.get("threshold") instanceof Number n ? n.doubleValue() : null;
        return ResponseEntity.ok(SuccessResponse.success(probeService.search(connId, sql, k, threshold)));
    }

    /**
     * body: {@code {dbConnectionId, sql?, sqlId?}} → {@code {elapsedMs, timedOut, capMs, status, error, recorded}}.
     * {@code sqlId} 가 오면(Bench 가 pool 항목 실측) SQL 은 서버에서 풀고 관측을 TRIAL 로 남긴다;
     * {@code sql} 만 오면 휘발성 프로브.
     */
    @PostMapping("/trial-run")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> trialRun(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        String sql = body.get("sql") instanceof String s ? s : null;
        Long sqlId = body.get("sqlId") instanceof Number n ? n.longValue() : null;
        // runId 는 화면이 만들어 보내는 취소 토큰 — 이 POST 는 실행이 끝나야 응답하므로 서버가 먼저
        // 돌려줄 수 없다. 없으면 취소 불가 실행이다.
        String runId = body.get("runId") instanceof String s && !s.isBlank() ? s.trim() : null;
        return ResponseEntity.ok(SuccessResponse.success(probeService.trialRun(connId, sqlId, sql, runId)));
    }

    /**
     * 실행 중인 실측을 <b>고객 DB 에서</b> 끊는다({@code Statement.cancel()}).
     * body: {@code {dbConnectionId, runId}} → {@code {cancelled, reason}}.
     *
     * <p>{@code cancelled=false} 를 성공으로 포장하지 않는다 — 이중화 배포에서 다른 인스턴스가 돌고
     * 있으면 {@code unknown-run} 이고, 그때 화면이 "끊었다"고 말하면 운영자가 부하가 멈춘 줄 안다.</p>
     */
    @PostMapping("/trial-run/cancel")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> cancelTrialRun(
            @RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        String runId = body.get("runId") instanceof String s ? s.trim() : null;
        QueryGuardTrialRunRegistry.CancelResult r = probeService.cancelTrialRun(connId, runId);
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("cancelled", r.cancelled(), "reason", r.reason())));
    }

    /**
     * Bench 테스트 대상 picker — 이 DbSource 의 풀(safe/candidate/blocked)을 실측시간과 함께 나열한다.
     * body: {@code {dbConnectionId}}.
     */
    @PostMapping("/bench/pool-candidates")
    public ResponseEntity<SuccessResponse<List<Map<String, Object>>>> benchPoolCandidates(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        return ResponseEntity.ok(SuccessResponse.success(benchService.poolCandidates(connId)));
    }

    /**
     * Bench 테스트 집합 적재 — 사용자가 고르고/추가한 SQL 묶음을 push(full replace).
     * probe 전에 필요. 풀 항목은 id 만, 추가 항목은 sql 을 함께 보낸다.
     * body: {@code {dbConnectionId, items:[{id, sql?}], runId?}}.
     *
     * <p>{@code runId} 를 주면 {@link #benchLoadProgress} 로 진행을 읽고 {@link #benchLoadCancel} 로
     * 끊을 수 있다 — 항목마다 text_store 를 읽으므로 집합이 크면 오래 돈다.</p>
     */
    @PostMapping("/bench/load-set")
    @SuppressWarnings("unchecked")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> benchLoadSet(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        List<Map<String, Object>> items = body.get("items") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();
        String runId = body.get("runId") instanceof String s ? s : null;
        return ResponseEntity.ok(SuccessResponse.success(
                benchService.loadTestSet(AuthContext.getCurrentUserId(), connId, items, runId)));
    }

    /**
     * 적재 진행 상황 — 적재 요청이 도는 동안 화면이 폴링한다. body: {@code {dbConnectionId, runId}}.
     *
     * <p>{@code found=false} 는 <b>실패가 아니다</b>: 아직 루프에 들어가기 전이거나, 이미 끝났거나,
     * 이중화에서 다른 인스턴스가 그 적재를 돌고 있다는 뜻이다(registry 는 인스턴스 로컬).</p>
     */
    @PostMapping("/bench/load-set/progress")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> benchLoadProgress(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        String runId = body.get("runId") instanceof String s ? s : null;
        QueryGuardBenchLoadRegistry.Snapshot snap = benchService.loadProgress(connId, runId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("found", snap.found());
        out.put("total", snap.total());
        out.put("done", snap.done());
        out.put("phase", snap.phase());
        out.put("current", snap.current());
        out.put("cancelled", snap.cancelled());
        return ResponseEntity.ok(SuccessResponse.success(out));
    }

    /**
     * 적재 중단 — 항목 경계에서 멈추고 {@code replace_pool} 을 보내지 않는다(bank 는 직전 상태 유지).
     * body: {@code {dbConnectionId, runId}} → {@code {known}}. {@code known=false} 는 "예약됨"이지 "멈췄음"이 아니다.
     */
    @PostMapping("/bench/load-set/cancel")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> benchLoadCancel(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        String runId = body.get("runId") instanceof String s ? s : null;
        return ResponseEntity.ok(SuccessResponse.success(Map.of("known", benchService.cancelLoad(connId, runId))));
    }

    /**
     * Bench 적재 상태 — 지금 bank 에 실제로 무엇이 올라가 있는지 되묻는다.
     * body: {@code {dbConnectionId}} → {@code {endpoint, received, entries, indexed, modelVersion}}.
     *
     * <p>bank 는 프로세스 메모리에만 있어 브라우저가 기억한 값으로는 알 수 없다 — 재기동하면
     * "적재했다"는 기억만 남고 실물은 사라진다.</p>
     */
    @PostMapping("/bench/bank-status")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> benchBankStatus(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        return ResponseEntity.ok(SuccessResponse.success(benchService.bankStatus(AuthContext.getCurrentUserId(), connId)));
    }

    /**
     * Bench 프로브 — 한 SQL 을 검색해 최근접 이웃을 본다. 먼저 load-set 이 필요.
     * 이웃별 실행시간 조인·순위 비교는 브라우저 몫.
     * body: {@code {dbConnectionId, sql, k?}}.
     */
    @PostMapping("/bench/probe")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> benchProbe(@RequestBody Map<String, Object> body) {
        long connId = requireConnectionId(body);
        String sql = body.get("sql") instanceof String s ? s : null;
        Integer k = body.get("k") instanceof Number n ? n.intValue() : null;
        return ResponseEntity.ok(SuccessResponse.success(benchService.probe(AuthContext.getCurrentUserId(), connId, sql, k)));
    }


    // 본문이 실어 온 접속은 시그니처에 안 보여 UniverseScopeGuardCoverageTest 가 못 잡는다 — 이 헬퍼를
    // 지나지 않는 핸들러는 남의 Universe 가 묶은 고객 DB 에 SQL 을 던지거나 그 풀을 읽는다.
    private long requireConnectionId(Map<String, Object> body) {
        Object raw = body.get("dbConnectionId");
        if (!(raw instanceof Number n)) {
            throw new IllegalArgumentException("dbConnectionId(number) 필수");
        }
        long connId = n.longValue();
        scopeGuard.requireConnection(connId);
        return connId;
    }
}

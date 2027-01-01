package com.daquv.quvi.controller;

import com.daquv.quvi.config.security.AuthContext;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.queryguard.QueryGuardSqlLifecycleService;
import com.daquv.quvi.service.queryguard.QueryGuardSqlQueryService;
import com.daquv.quvi.service.queryguard.QueryGuardSettingsResolver;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.util.ListSort;
import com.daquv.quvi.util.PageBounds;
import com.daquv.quvi.entity.QueryGuardSql;
import com.daquv.quvi.entity.QueryGuardSqlState;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * Query Guard SQL 생명주기 운영 API. safe/candidate/blocked 는 서로 다른 자원이 아니라 같은 자원의
 * 상태이므로 <b>상태 파라미터 하나</b>로 받는다 — ⛔ 상태별로 경로를 나누지 말 것.
 *
 * <p>HTTP 메서드 GET/POST only(CLAUDE.md 전 seam 규약): 조회=GET, 생성/변경=POST.</p>
 *
 * <p>모든 핸들러는 대상 DbSource 를 호출자가 선 Universe 가 묶었는지 잰다 — pool 행에는 고객 SQL 본문(리터럴
 * 포함)이 있고, pool 을 바꾸면 그 DbSource 의 차단 게이트가 넓어지거나 좁아진다. id 로 지목하는 경로는 행의
 * DbSource 로 되짚는다.</p>
 */
@Slf4j
@RestController
@RequestMapping("/query-guard")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "quvi.query-guard.enabled", havingValue = "true")
public class QueryGuardPoolController {

    // 파생 질의로 읽어 비어 있을 수 있는 열(출처)은 없다 — Spring Data 가 파생 질의의 NULLS LAST 를 거절한다.
    public static final ListSort<ListSort.Property> SQL_SORT = ListSort.of("changed", Sort.Direction.DESC, Map.of(
            "id", ListSort.Property.of("id"),
            "changed", ListSort.Property.of("stateChangedAt"),
            "created", ListSort.Property.of("createdAt")));

    private final QueryGuardSqlLifecycleService lifecycle;
    private final QueryGuardSqlQueryService queryService;
    private final QueryGuardSettingsResolver settingsResolver;
    private final UniverseScopeGuard scopeGuard;

    @GetMapping("/pool/summary")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> summary(@RequestParam Long dbConnectionId) {
        scopeGuard.requireConnection(dbConnectionId);
        // 반드시 DbSource 별 유효값 — summary 가 이 값으로 mature 를 계산하므로, 전역값을 넘기면
        // 개요의 mature 판정이 실제 게이트와 어긋난다.
        return ResponseEntity.ok(SuccessResponse.success(queryService.summary(
                dbConnectionId,
                settingsResolver.minSafePoolSizeFor(dbConnectionId),
                settingsResolver.similarityBlockThresholdFor(dbConnectionId),
                settingsResolver.safetyTtlDays())));
    }

    /**
     * 상태별 SQL 목록. 행에는 파생값(최근 야간 실측·라이브 소요·차단 횟수)이 함께 실린다 —
     * 목록에서의 판단 근거라 상세로 미루면 화면이 못 쓰인다. {@code dbConnectionId} 를 비우면 호출자 Universe 가
     * 묶은 DbSource 전부다 — 배포 전체가 아니다.
     */
    @GetMapping("/sql")
    public ResponseEntity<SuccessResponse<Page<Map<String, Object>>>> list(
            @RequestParam(required = false) Long dbConnectionId,
            @RequestParam QueryGuardSqlState state,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        List<Long> connIds;
        if (dbConnectionId != null) {
            scopeGuard.requireConnection(dbConnectionId);
            connIds = List.of(dbConnectionId);
        } else {
            connIds = scopeGuard.requireCallerConnectionIds();
        }
        Pageable pageable = PageBounds.of(page, size, ListSort.toSort(SQL_SORT.resolve(sort), "id"));
        return ResponseEntity.ok(SuccessResponse.success(
                queryService.listByState(connIds, state, pageable)));
    }

    /** 한 SQL 의 전체 이력 — 판정·실행·전이·튜닝 시도. "왜 지금 이 상태인가"의 근거. */
    @GetMapping("/sql/{id}")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> detail(@PathVariable Long id) {
        requireOwnSql(id);
        return ResponseEntity.ok(SuccessResponse.success(queryService.detail(id)));
    }

    /**
     * 직접 등록 — 운영자가 야간 튜닝을 기다리지 않고 SQL 을 직접 SAFE 에 넣는다. 빈 pool 을 채우는
     * cold-start seed 이자, 튜닝이 반복 실패할 때의 escape hatch. body: {dbConnectionId, sql}.
     *
     * <p>{@code outcome} 은 CREATED|PROMOTED|ALREADY_SAFE — 같은 SQL 은 해시로 한 행이라 재등록이
     * no-op 이고, 그것을 화면에 알려 주지 않으면 "등록이 안 된다"로 읽힌다.</p>
     */
    @PostMapping("/sql/inject")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> injectSafe(@RequestBody Map<String, Object> body) {
        Object connIdRaw = body.get("dbConnectionId");
        String sql = body.get("sql") instanceof String s ? s : null;
        if (!(connIdRaw instanceof Number n) || sql == null || sql.isBlank()) {
            throw new IllegalArgumentException("dbConnectionId(number) 와 sql(non-blank) 필수");
        }
        scopeGuard.requireConnection(n.longValue());
        QueryGuardSqlLifecycleService.InjectResult r = lifecycle.injectSafe(n.longValue(), sql,
                AuthContext.getCurrentUserIdOrNull());
        return ResponseEntity.ok(SuccessResponse.success(Map.of(
                "id", r.row().getId(),
                "state", r.row().getState(),
                "outcome", r.outcome())));
    }

    /**
     * 직접 등록 일괄 — cold-start seed. 게이트는 안전 SQL 이 최소 건수에 닿아야 차단을
     * 시작하므로 한 건씩으로는 신규 DbSource 에서 기능이 켜지지 않는다. body: {dbConnectionId, sqls: [...], lines: [...]}.
     * 파일 파싱은 web_quvi 가 맡고 여기는 SQL 목록만 받는다. {@code lines} 는 sqls 와 같은 길이의 시트 행 번호이고, 없으면
     * 목록 자리(1부터)로 센다.
     */
    @PostMapping("/sql/inject/bulk")
    public ResponseEntity<SuccessResponse<QueryGuardSqlLifecycleService.BulkInjectResult>> injectSafeBulk(
            @RequestBody Map<String, Object> body) {
        Object connIdRaw = body.get("dbConnectionId");
        Object sqlsRaw = body.get("sqls");
        if (!(connIdRaw instanceof Number n) || !(sqlsRaw instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalArgumentException("dbConnectionId(number) 와 sqls(non-empty array) 필수");
        }
        scopeGuard.requireConnection(n.longValue());
        List<String> sqls = list.stream().map(o -> o == null ? null : String.valueOf(o)).toList();
        List<Integer> lines = null;
        if (body.get("lines") instanceof List<?> raw) {
            if (raw.size() != sqls.size() || !raw.stream().allMatch(Number.class::isInstance)) {
                throw new IllegalArgumentException("lines 는 sqls 와 같은 길이의 숫자 배열");
            }
            lines = raw.stream().map(o -> ((Number) o).intValue()).toList();
        }
        return ResponseEntity.ok(SuccessResponse.success(
                lifecycle.injectSafeBulk(n.longValue(), sqls, lines, AuthContext.getCurrentUserIdOrNull())));
    }

    /**
     * SAFE 에서 내린다(운영자 수동 강등). ⛔ 행을 지우지 말 것 — 상태만 바꿔야 "왜 빠졌나"가 남는다.
     */
    @PostMapping("/sql/{id}/demote")
    public ResponseEntity<SuccessResponse<Void>> demote(@PathVariable Long id,
                                                        @RequestBody(required = false) Map<String, Object> body) {
        requireOwnSql(id);
        String note = body != null && body.get("note") instanceof String s ? s : null;
        lifecycle.demoteSafe(id, note);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /**
     * 차단 SQL 을 재실측 대상(CANDIDATE)으로 되돌린다.
     * 운영자가 안전을 선언하는 게 아니라 야간 실측에 재심을 요청하는 것이다.
     */
    @PostMapping("/sql/{id}/requeue")
    public ResponseEntity<SuccessResponse<Void>> requeue(@PathVariable Long id,
                                                         @RequestBody(required = false) Map<String, Object> body) {
        requireOwnSql(id);
        String note = body != null && body.get("note") instanceof String s ? s : null;
        lifecycle.requeueBlocked(id, note);
        return ResponseEntity.ok(SuccessResponse.success(null));
    }

    /**
     * 완전 삭제 — 행과 이력을 함께 지운다. <b>상태를 고치려는 것이면 demote/requeue 를 쓴다</b>;
     * 이 경로는 잘못 등록한 SQL 처럼 고칠 상태가 없을 때다(되돌릴 수 없다).
     */
    @PostMapping("/sql/{id}/delete")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> delete(@PathVariable Long id) {
        requireOwnSql(id);
        int deleted = lifecycle.deleteSql(id);
        return ResponseEntity.ok(SuccessResponse.success(Map.of("deleted", deleted)));
    }

    /**
     * 목록에서 고른 여러 건 삭제 — <b>한 트랜잭션</b>이라 절반만 지워진 상태가 남지 않는다
     * (건별 호출을 반복하면 그 보장이 없다). body: {@code {ids:[...]}} → {@code {deleted}}.
     * 삭제는 경로 끝이 삭제 접미사({@code /delete})여야 해서 일괄 경로를 {@code /sql/bulk/delete} 로 둔다.
     */
    @PostMapping("/sql/bulk/delete")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> deleteBulk(
            @RequestBody Map<String, Object> body) {
        if (!(body.get("ids") instanceof List<?> raw) || raw.isEmpty()) {
            throw new IllegalArgumentException("ids(non-empty array) 필수");
        }
        List<Long> ids = raw.stream()
                .filter(Number.class::isInstance)
                .map(o -> ((Number) o).longValue())
                .toList();
        if (ids.isEmpty()) {
            throw new IllegalArgumentException("ids 에 숫자 id 가 없습니다");
        }
        // 한 건이라도 남의 Universe 면 전부 거절한다 — 한 트랜잭션 약속과 같은 이유로 일부만 지우지 않는다.
        lifecycle.dbConnectionIdsOf(ids).forEach(scopeGuard::requireConnection);
        return ResponseEntity.ok(SuccessResponse.success(
                Map.of("deleted", lifecycle.deleteSqlsAndResync(ids))));
    }

    private void requireOwnSql(Long id) {
        QueryGuardSql row = lifecycle.findById(id);
        if (row == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND, "Query Guard SQL 을 찾을 수 없습니다: " + id);
        }
        scopeGuard.requireConnection(row.getDbConnectionId());
    }
}
